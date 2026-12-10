package com.siva.commerceflow;

import com.siva.commerceflow.auth.AuthService;
import com.siva.commerceflow.cart.CartService;
import com.siva.commerceflow.catalog.*;
import com.siva.commerceflow.inventory.InventoryService;
import com.siva.commerceflow.notification.*;
import com.siva.commerceflow.order.*;
import com.siva.commerceflow.payment.SimulatedPaymentService;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.apache.kafka.clients.consumer.*;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

@SpringBootTest(properties = {"spring.config.import=", "app.messaging.enabled=true", "app.outbox.scheduling-enabled=false",
        "app.cache.enabled=true", "app.cache.ttl-seconds=2", "spring.kafka.producer.properties.delivery.timeout.ms=1500",
        "spring.kafka.producer.properties.request.timeout.ms=500", "spring.kafka.producer.properties.max.block.ms=1000"})
@Testcontainers
@DirtiesContext
class MessagingCacheTests {
    @Container static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");
    @Container static final KafkaContainer broker = new KafkaContainer("apache/kafka:4.0.0");
    @Container static final GenericContainer<?> redisContainer = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);
    static final String secret;
    static { byte[] b = new byte[32]; new SecureRandom().nextBytes(b); secret = Base64.getEncoder().encodeToString(b); }
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", postgres::getJdbcUrl);
        r.add("spring.datasource.username", postgres::getUsername);
        r.add("spring.datasource.password", postgres::getPassword);
        r.add("spring.kafka.bootstrap-servers", broker::getBootstrapServers);
        r.add("spring.data.redis.host", redisContainer::getHost);
        r.add("spring.data.redis.port", () -> redisContainer.getMappedPort(6379));
        r.add("app.jwt-secret", () -> secret);
    }
    @Autowired AuthService auth;
    @Autowired ProductService products;
    @Autowired CartService carts;
    @Autowired InventoryService inventory;
    @Autowired CheckoutService checkout;
    @Autowired OrderService orders;
    @Autowired OutboxPublisher publisher;
    @Autowired NotificationConsumer notifications;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired JdbcClient jdbc;
    @Autowired ProductDetailReader cache;
    @Autowired StringRedisTemplate redis;
    @Autowired TransactionTemplate tx;
    @Autowired OutboxAdminController outboxAdmin;

    long product() { return products.createProduct(request("Original", "9.95")).id(); }
    CreateProductRequest request(String name, String price) {
        return new CreateProductRequest(name, "CACHE-" + UUID.randomUUID(), new BigDecimal(price), null);
    }
    OrderService.Detail order() {
        long user = auth.register(UUID.randomUUID() + "@example.test", "test-only-password").id();
        long product = product();
        inventory.adjust(product, 3, "Integration stock", user);
        return checkout.checkout(user, UUID.randomUUID().toString(), new CheckoutService.Request(
                carts.set(user, product, 1).version(), SimulatedPaymentService.Outcome.SUCCESS));
    }
    String payload(UUID order) { return jdbc.sql("select payload from outbox where aggregate_id=?").param(order).query(String.class).single(); }
    long count(UUID order) { return jdbc.sql("select count(*) from notifications where order_id=?").param(order).query(Long.class).single(); }
    void drain() { for (int i=0; i<30 && publisher.publishNext(); i++) { /* bounded drain */ } }

    @Test void durablePendingEventRecoversWithRecreatedPublisherAndDeduplicatesCrashWindow() throws Exception {
        var order = order();
        String event = payload(order.id());
        assertThat(count(order.id())).isZero();
        // Broker accepted this event, but no outbox completion is recorded: simulate the crash window.
        kafka.send(MessagingConfig.TOPIC, order.id().toString(), event).get(15, TimeUnit.SECONDS);
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(count(order.id())).isEqualTo(1));
        tx.executeWithoutResult(status -> new OutboxPublisher(jdbc, kafka).publishNext());
        drain();
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                assertThat(jdbc.sql("select published_at is not null from outbox where aggregate_id=?").param(order.id()).query(Boolean.class).single()).isTrue());
        // Another duplicate, with an explicit synchronous consumer call to prove atomic dedup.
        notifications.accept(event);
        assertThat(count(order.id())).isEqualTo(1);
    }

    @Test void notificationMarkerAndInsertionRollbackTogetherAndConcurrentDuplicatesAreAtomic() throws Exception {
        var order = order(); String event = payload(order.id());
        tx.executeWithoutResult(status -> { notifications.accept(event); status.setRollbackOnly(); });
        assertThat(count(order.id())).isZero();
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Void> run = () -> { start.await(); notifications.accept(event); return null; };
            var a=pool.submit(run); var b=pool.submit(run); start.countDown();
            a.get(10, TimeUnit.SECONDS); b.get(10, TimeUnit.SECONDS);
        }
        assertThat(count(order.id())).isEqualTo(1);
    }

    @Test void invalidEventReachesDeadLetterTopicAfterBoundedRetries() throws Exception {
        String marker = UUID.randomUUID().toString();
        var config = new HashMap<String,Object>();
        config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, broker.getBootstrapServers());
        config.put(ConsumerConfig.GROUP_ID_CONFIG, "dlt-test-" + marker);
        config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        try (var consumer = new KafkaConsumer<String,String>(config)) {
            consumer.subscribe(List.of(MessagingConfig.DLT));
            kafka.send(MessagingConfig.TOPIC, marker, "{\"version\":999}").get(15, TimeUnit.SECONDS);
            var seen = new java.util.concurrent.atomic.AtomicBoolean();
            await().atMost(Duration.ofSeconds(25)).until(() -> {
                consumer.poll(Duration.ofMillis(300)).forEach(r -> { if (marker.equals(r.key())) seen.set(true); });
                return seen.get();
            });
        }
    }

    @Test void redisHitMissTtlCommitInvalidationAndRollback() {
        long id = product();
        double initialHits = cache.statistics().get("hit"), initialMisses = cache.statistics().get("miss");
        assertThat(cache.get(id).name()).isEqualTo("Original");
        assertThat(cache.get(id).name()).isEqualTo("Original");
        assertThat(cache.statistics().get("hit")).isEqualTo(initialHits+1);
        assertThat(cache.statistics().get("miss")).isEqualTo(initialMisses+1);
        String oldKey = "commerceflow:product:" + id + ":v0";
        tx.executeWithoutResult(status -> { products.update(id, request("Rolled back", "14.95")); status.setRollbackOnly(); });
        assertThat(redis.hasKey(oldKey)).isTrue();
        assertThat(cache.get(id).name()).isEqualTo("Original");
        products.update(id, request("Committed", "24.95"));
        assertThat(redis.hasKey(oldKey)).isFalse();
        assertThat(cache.get(id).name()).isEqualTo("Committed");
        String key = "commerceflow:product:" + id + ":v1";
        await().atMost(Duration.ofSeconds(6)).until(() -> !Boolean.TRUE.equals(redis.hasKey(key)));
        double misses = cache.statistics().get("miss");
        cache.get(id);
        assertThat(cache.statistics().get("miss")).isEqualTo(misses+1);
        products.deactivate(id);
        assertThatThrownBy(() -> cache.get(id)).hasMessageContaining("Product not found");
        System.out.println("CACHE EVIDENCE: one repeated read produced a hit; TTL/commit invalidation produced misses.");
    }

    @Test void redisUnavailableFallsBackAndDeactivationStillHidesProduct() {
        long id = product(); cache.get(id);
        redisContainer.getDockerClient().pauseContainerCmd(redisContainer.getContainerId()).exec();
        try {
            double errors = cache.statistics().get("error");
            assertThat(cache.get(id).name()).isEqualTo("Original");
            assertThat(cache.statistics().get("error")).isGreaterThan(errors);
            products.update(id, request("Database remains authoritative", "34.95"));
            assertThat(cache.get(id).price()).isEqualByComparingTo("34.95");
            products.deactivate(id);
            assertThatThrownBy(() -> cache.get(id)).hasMessageContaining("Product not found");
        } finally { redisContainer.getDockerClient().unpauseContainerCmd(redisContainer.getContainerId()).exec(); }
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            try (var connection = redis.getConnectionFactory().getConnection()) { assertThat(connection.ping()).isEqualTo("PONG"); }
        });
    }

    @Test void cachedProductAlwaysShowsLiveAvailabilityAcrossRestockSaleAndCancellation() {
        long user = auth.register(UUID.randomUUID() + "@example.test", "test-only-password").id();
        long id = product();
        assertThat(cache.get(id).availableQuantity()).isZero();
        String key = "commerceflow:product:" + id + ":v0";
        // Keep the stale zero-stock payload alive throughout this test; no TTL or eviction rescue.
        redis.expire(key, Duration.ofMinutes(5));
        String cached = redis.opsForValue().get(key);
        double hits = cache.statistics().get("hit");
        inventory.adjust(id, 1, "Restock cached product", user);
        assertThat(cache.get(id).availableQuantity()).isEqualTo(1);
        var request = new CheckoutService.Request(carts.set(user, id, 1).version(), SimulatedPaymentService.Outcome.SUCCESS);
        String checkoutKey = UUID.randomUUID().toString();
        var order = checkout.checkout(user, checkoutKey, request);
        assertThat(cache.get(id).availableQuantity()).isZero();
        assertThat(checkout.checkout(user, checkoutKey, request)).isEqualTo(order);
        orders.cancel(order.id(), user);
        assertThat(cache.get(id).availableQuantity()).isEqualTo(1);
        inventory.adjust(id, -1, "Remove final available unit", user);
        assertThat(cache.get(id).availableQuantity()).isZero();
        assertThat(cache.statistics().get("hit")).isEqualTo(hits + 4);
        assertThat(redis.opsForValue().get(key)).isEqualTo(cached);
    }

    @Test void producerOutageParksAfterFiveAttemptsAndExplicitRetryRecovers() {
        drain();
        var order = order();
        UUID eventId = jdbc.sql("select event_id from outbox where aggregate_id=?").param(order.id()).query(UUID.class).single();
        broker.getDockerClient().pauseContainerCmd(broker.getContainerId()).exec();
        try {
            for (int attempt = 1; attempt <= 5; attempt++) {
                // Advance the durable retry schedule in this isolated database; no timing sleeps.
                jdbc.sql("update outbox set next_attempt_at=current_timestamp where event_id=?").param(eventId).update();
                assertThat(publisher.publishNext()).isTrue();
                assertThat(jdbc.sql("select attempts from outbox where event_id=?").param(eventId).query(Integer.class).single()).isEqualTo(attempt);
            }
            assertThat(jdbc.sql("select dead from outbox where event_id=?").param(eventId).query(Boolean.class).single()).isTrue();
            assertThat(publisher.publishNext()).isFalse();
            assertThat(count(order.id())).isZero();
        } finally { broker.getDockerClient().unpauseContainerCmd(broker.getContainerId()).exec(); }
        outboxAdmin.retry(eventId);
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            publisher.publishNext();
            assertThat(jdbc.sql("select published_at is not null from outbox where event_id=?").param(eventId).query(Boolean.class).single()).isTrue();
        });
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(count(order.id())).isEqualTo(1));
    }
}
