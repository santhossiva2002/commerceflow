package com.siva.commerceflow;

import com.siva.commerceflow.auth.*;
import com.siva.commerceflow.catalog.*;
import com.siva.commerceflow.cart.CartService;
import com.siva.commerceflow.inventory.InventoryService;
import com.siva.commerceflow.order.*;
import com.siva.commerceflow.payment.SimulatedPaymentService;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"spring.config.import=", "app.messaging.enabled=false", "app.cache.enabled=false"})
@AutoConfigureMockMvc(print = org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint.NONE)
@Testcontainers
class CommerceflowApplicationTests {
    @Container static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17");
    static final String secret;
    static { byte[] bytes = new byte[32]; new SecureRandom().nextBytes(bytes); secret = Base64.getEncoder().encodeToString(bytes); }
    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", postgres::getJdbcUrl);
        r.add("spring.datasource.username", postgres::getUsername);
        r.add("spring.datasource.password", postgres::getPassword);
        r.add("app.jwt-secret", () -> secret);
    }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AuthService auth;
    @Autowired ProductService products;
    @Autowired JdbcClient jdbc;
    @Autowired CartService carts;
    @Autowired InventoryService inventory;
    @Autowired CheckoutService checkout;
    @Autowired OrderService orders;
    @Autowired org.springframework.transaction.support.TransactionTemplate transaction;

    String email() { return UUID.randomUUID() + "@example.test"; }
    String customer() { return auth.register(email(), "test-only-password").accessToken(); }
    String admin() {
        String email = email();
        auth.provision(email, "test-only-password", Account.Role.ADMIN);
        return auth.login(email, "test-only-password").accessToken();
    }
    CreateProductRequest productRequest(String sku) { return new CreateProductRequest("Test product", sku, new BigDecimal("19.95"), null); }

    @Test void contextLoadsAndMigrationsApplyOnFreshPostgres() {
        assertThat(jdbc.sql("select count(*) from flyway_schema_history where success").query(Long.class).single()).isEqualTo(3);
        assertThat(TimeZone.getDefault().getID()).isEqualTo("UTC");
    }
    @Test void catalogueValidationSecurityNormalizationAndDeactivation() throws Exception {
        String body = json.writeValueAsString(productRequest(" test-" + UUID.randomUUID() + " "));
        mvc.perform(post("/api/v1/products").contentType("application/json").content(body))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.status").value(401));
        mvc.perform(post("/api/v1/products").header("Authorization", "Bearer " + customer()).contentType("application/json").content(body))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.status").value(403));
        String token = admin();
        var result = mvc.perform(post("/api/v1/products").header("Authorization", "Bearer " + token).contentType("application/json").content(body))
                .andExpect(status().isCreated()).andExpect(header().exists("Location")).andReturn();
        var created = json.readTree(result.getResponse().getContentAsString());
        long id = created.get("id").asLong();
        assertThat(created.get("sku").asString()).startsWith("TEST-").doesNotContain(" ");
        mvc.perform(get("/api/v1/products/" + id)).andExpect(status().isOk()).andExpect(jsonPath("$.price").value(19.95));
        mvc.perform(post("/api/v1/products").header("Authorization", "Bearer " + token).contentType("application/json").content(body))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("SKU already exists"));
        mvc.perform(post("/api/v1/products").header("Authorization", "Bearer " + token).contentType("application/json")
                .content("{\"name\":\"\",\"sku\":\"\",\"price\":0}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fieldErrors.name").exists());
        mvc.perform(post("/api/v1/products").header("Authorization", "Bearer " + token).contentType("application/json").content("{"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.status").value(400));
        mvc.perform(get("/api/v1/products/no-number")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/products?size=101")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/products?sort=passwordHash")).andExpect(status().isBadRequest());
        mvc.perform(delete("/api/v1/products/" + id).header("Authorization", "Bearer " + token)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/products/" + id)).andExpect(status().isNotFound());
        assertThat(jdbc.sql("select active from products where id=?").param(id).query(Boolean.class).single()).isFalse();
    }
    @Test void publicRegistrationCannotChooseAdminAndPasswordsAreHashed() throws Exception {
        String email = email();
        mvc.perform(post("/api/v1/auth/register").contentType("application/json")
                .content(json.writeValueAsString(Map.of("email", email, "password", "test-only-password", "role", "ADMIN"))))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/auth/register").contentType("application/json")
                .content(json.writeValueAsString(Map.of("email", email, "password", "test-only-password"))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.role").value("CUSTOMER"));
        assertThat(jdbc.sql("select password_hash from accounts where email=?").param(email).query(String.class).single())
                .startsWith("$2").isNotEqualTo("test-only-password");
        mvc.perform(post("/api/v1/auth/login").contentType("application/json")
                .content(json.writeValueAsString(Map.of("email", email, "password", "incorrect-password"))))
                .andExpect(status().isUnauthorized());
    }
    @Test void concurrentDuplicateSkuHasOneWinnerInPostgres() throws Exception {
        var start = new CountDownLatch(1);
        String sku = "RACE-" + UUID.randomUUID();
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Boolean> create = () -> {
                start.await();
                try { products.createProduct(productRequest(sku)); return true; }
                catch (org.springframework.dao.DataIntegrityViolationException expected) { return false; }
            };
            var first = pool.submit(create); var second = pool.submit(create); start.countDown();
            assertThat(List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS))).containsExactlyInAnyOrder(true, false);
        }
        assertThat(jdbc.sql("select count(*) from products where sku=?").param(sku.toUpperCase(Locale.ROOT)).query(Long.class).single()).isEqualTo(1);
    }

    long account() { return auth.register(email(), "test-only-password").id(); }
    long stocked(long actor, int quantity) {
        long id = products.createProduct(productRequest("STOCK-" + UUID.randomUUID())).id();
        if (quantity > 0) inventory.adjust(id, quantity, "Test initial stock", actor);
        return id;
    }
    CheckoutService.Request intent(long version, boolean success) {
        return new CheckoutService.Request(version, success ? SimulatedPaymentService.Outcome.SUCCESS : SimulatedPaymentService.Outcome.FAILURE);
    }

    @Test void checkoutSnapshotsPricesAndReplaysLostResponseAfterCartClears() {
        long user = account(), product = stocked(user, 4);
        long version = carts.set(user, product, 2).version();
        products.update(product, new CreateProductRequest("Authoritative name", "SNAP-" + UUID.randomUUID(), new BigDecimal("25.00"), null));
        String key = UUID.randomUUID().toString();
        var request = intent(version, true);
        var first = checkout.checkout(user, key, request);
        assertThat(first.total()).isEqualByComparingTo("50.00");
        assertThat(first.status()).isEqualTo("CONFIRMED");
        assertThat(carts.get(user).items()).isEmpty();
        assertThat(inventory.get(product).available()).isEqualTo(2);
        assertThat(inventory.get(product).reserved()).isZero();
        products.update(product, new CreateProductRequest("Changed later", "LATER-" + UUID.randomUUID(), new BigDecimal("99.00"), null));
        assertThat(orders.detail(first.id(), user, false).items().getFirst().name()).isEqualTo("Authoritative name");
        orders.fulfil(first.id(), OrderService.Fulfilment.PROCESSING);
        assertThat(checkout.checkout(user, key, request)).isEqualTo(first);
        assertThatThrownBy(() -> checkout.checkout(user, key, intent(version, false)))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class).hasMessageContaining("different request");
        assertThat(jdbc.sql("select count(*) from payments where order_id=?").param(first.id()).query(Long.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("select count(*) from outbox where aggregate_id=?").param(first.id()).query(Long.class).single()).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.sql("update order_items set name='mutated' where order_id=?").param(first.id()).update())
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
    }

    @Test void concurrentIdenticalCheckoutProducesOneOrderAndPayment() throws Exception {
        long user = account(), product = stocked(user, 3);
        var request = intent(carts.set(user, product, 1).version(), true);
        String key = UUID.randomUUID().toString();
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<OrderService.Detail> run = () -> { start.await(); return checkout.checkout(user, key, request); };
            var a = pool.submit(run); var b = pool.submit(run); start.countDown();
            assertThat(a.get(15, TimeUnit.SECONDS)).isEqualTo(b.get(15, TimeUnit.SECONDS));
        }
        assertThat(jdbc.sql("select count(*) from orders where customer_id=?").param(user).query(Long.class).single()).isEqualTo(1);
        assertThat(inventory.get(product).onHand()).isEqualTo(2);
    }

    @Test void finalUnitConcurrencyCannotOversellAcrossCustomers() throws Exception {
        long first = account(), second = account(), product = stocked(first, 1);
        var a = intent(carts.set(first, product, 1).version(), true);
        var b = intent(carts.set(second, product, 1).version(), true);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var one = pool.submit(() -> checkoutResult(first, "same-key", a, start));
            var two = pool.submit(() -> checkoutResult(second, "same-key", b, start)); start.countDown();
            assertThat(List.of(one.get(15, TimeUnit.SECONDS), two.get(15, TimeUnit.SECONDS))).containsExactlyInAnyOrder("CONFIRMED", "CONFLICT");
        }
        assertThat(inventory.get(product).onHand()).isZero();
        assertThat(inventory.get(product).reserved()).isZero();
    }
    String checkoutResult(long user, String key, CheckoutService.Request request, CountDownLatch start) throws Exception {
        start.await();
        try { return checkout.checkout(user, key, request).status(); }
        catch (org.springframework.web.server.ResponseStatusException e) {
            assertThat(e.getStatusCode().value()).isEqualTo(409); return "CONFLICT";
        }
    }

    @Test void partialReservationRollbackAllowsSameKeyRetry() {
        long user = account(), first = stocked(user, 2), last = stocked(user, 1);
        carts.set(user, first, 1);
        var request = intent(carts.set(user, last, 1).version(), true);
        inventory.adjust(last, -1, "Stock changed after adding to cart", user);
        String key = UUID.randomUUID().toString();
        assertThatThrownBy(() -> checkout.checkout(user, key, request)).hasMessageContaining("Insufficient stock");
        assertThat(inventory.get(first).reserved()).isZero();
        assertThat(inventory.get(first).onHand()).isEqualTo(2);
        assertThat(jdbc.sql("select count(*) from orders where customer_id=?").param(user).query(Long.class).single()).isZero();
        assertThat(jdbc.sql("select count(*) from checkout_requests where customer_id=?").param(user).query(Long.class).single()).isZero();
        inventory.adjust(last, 1, "Restock for retry", user);
        assertThat(checkout.checkout(user, key, request).status()).isEqualTo("CONFIRMED");
    }

    void availability(long product, int expected) throws Exception {
        mvc.perform(get("/api/v1/products/" + product)).andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(true)).andExpect(jsonPath("$.availableQuantity").value(expected));
        String sku = products.getProductById(product).sku();
        mvc.perform(get("/api/v1/products").param("search", sku)).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(product))
                .andExpect(jsonPath("$.content[0].availableQuantity").value(expected));
    }

    @Test void stockAvailabilityApiRejectsWithoutMutationAndReplaysCheckoutAfterSelloutAndRestock() throws Exception {
        var buyer = auth.register(email(), "test-only-password");
        long product = stocked(buyer.id(), 0);
        String bearer = "Bearer " + buyer.accessToken(), path = "/api/v1/cart/items/" + product;
        var empty = carts.get(buyer.id());
        availability(product, 0);
        mvc.perform(put(path).header("Authorization", bearer).contentType("application/json").content("{\"quantity\":1}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message").value("Out of stock."));
        assertThat(carts.get(buyer.id())).isEqualTo(empty);
        inventory.adjust(product, 1, "Restock sold-out product", buyer.id());
        availability(product, 1);
        mvc.perform(put(path).header("Authorization", bearer).contentType("application/json").content("{\"quantity\":2}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("Only 1 left."));
        assertThat(carts.get(buyer.id())).isEqualTo(empty);
        mvc.perform(put(path).header("Authorization", bearer).contentType("application/json").content("{\"quantity\":1}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].quantity").value(1))
                .andExpect(jsonPath("$.items[0].availableQuantity").value(1));
        // A second buyer can also add the last unit: carts do not reserve it.
        long other = account();
        carts.set(other, product, 1);
        assertThat(inventory.get(product).reserved()).isZero();
        var request = intent(carts.get(buyer.id()).version(), true);
        String body = json.writeValueAsString(request), key = UUID.randomUUID().toString();
        var first = mvc.perform(post("/api/v1/checkout").header("Authorization", bearer).header("Idempotency-Key", key)
                .contentType("application/json").content(body)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("CONFIRMED")).andReturn().getResponse().getContentAsString();
        availability(product, 0);
        assertThatThrownBy(() -> checkout.checkout(other, "stale-cart", intent(carts.get(other).version(), true)))
                .hasMessageContaining("Insufficient stock");
        mvc.perform(post("/api/v1/checkout").header("Authorization", bearer).header("Idempotency-Key", key)
                .contentType("application/json").content(body)).andExpect(status().isCreated()).andExpect(content().json(first));
        assertThat(carts.get(buyer.id()).items()).isEmpty();
        inventory.adjust(product, 1, "Restock after completed sale", buyer.id());
        availability(product, 1);
        mvc.perform(put(path).header("Authorization", bearer).contentType("application/json").content("{\"quantity\":1}"))
                .andExpect(status().isOk());
        var newCart = carts.get(buyer.id());
        // Replaying the original checkout must not consume the newly populated cart or stock.
        mvc.perform(post("/api/v1/checkout").header("Authorization", bearer).header("Idempotency-Key", key)
                .contentType("application/json").content(body)).andExpect(status().isCreated()).andExpect(content().json(first));
        assertThat(carts.get(buyer.id())).isEqualTo(newCart);
        availability(product, 1);
    }

    @Test void cartAllowsReductionsAndRemovalAfterStockDropsWithoutReservingOrClamping() throws Exception {
        var buyer = auth.register(email(), "test-only-password");
        long product = stocked(buyer.id(), 3);
        carts.set(buyer.id(), product, 3);
        inventory.adjust(product, -3, "Stock dropped after cart was filled", buyer.id());
        String bearer = "Bearer " + buyer.accessToken(), path = "/api/v1/cart/items/" + product;
        var before = carts.get(buyer.id());
        mvc.perform(put(path).header("Authorization", bearer).contentType("application/json").content("{\"quantity\":4}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("Out of stock."));
        assertThat(carts.get(buyer.id())).isEqualTo(before);
        mvc.perform(put(path).header("Authorization", bearer).contentType("application/json").content("{\"quantity\":2}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].quantity").value(2))
                .andExpect(jsonPath("$.items[0].availableQuantity").value(0));
        var reduced = carts.get(buyer.id());
        assertThat(carts.set(buyer.id(), product, 2)).isEqualTo(reduced);
        products.deactivate(product);
        mvc.perform(put(path).header("Authorization", bearer).contentType("application/json").content("{\"quantity\":1}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].quantity").value(1));
        mvc.perform(delete(path).header("Authorization", bearer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        assertThat(inventory.get(product).onHand()).isZero();
        assertThat(inventory.get(product).reserved()).isZero();
    }

    @Test void catalogueAndCartUseSellableQuantityExcludingReservations() throws Exception {
        var buyer = auth.register(email(), "test-only-password");
        long product = stocked(buyer.id(), 3);
        // Seed a reservation in this disposable test database to distinguish available from on-hand.
        jdbc.sql("update inventory set reserved=2 where product_id=?").param(product).update();
        availability(product, 1);
        mvc.perform(put("/api/v1/cart/items/" + product).header("Authorization", "Bearer " + buyer.accessToken())
                .contentType("application/json").content("{\"quantity\":2}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("Only 1 left."));
        assertThat(carts.get(buyer.id()).items()).isEmpty();
        assertThat(carts.set(buyer.id(), product, 1).items().getFirst().availableQuantity()).isEqualTo(1);
        assertThat(inventory.get(product).reserved()).isEqualTo(2);
    }

    @Test void paymentFailureReleasesStockAndKeepsHistoryAndCart() {
        long user = account(), product = stocked(user, 5);
        var request = intent(carts.set(user, product, 2).version(), false);
        String key = UUID.randomUUID().toString();
        var failed = checkout.checkout(user, key, request);
        assertThat(failed.status()).isEqualTo("PAYMENT_FAILED");
        assertThat(failed.paymentStatus()).isEqualTo("FAILED");
        assertThat(failed.history()).extracting(OrderService.History::status).containsExactly("PENDING_PAYMENT", "PAYMENT_FAILED");
        assertThat(inventory.get(product).onHand()).isEqualTo(5);
        assertThat(inventory.get(product).reserved()).isZero();
        assertThat(carts.get(user).items()).hasSize(1);
        assertThat(checkout.checkout(user, key, request)).isEqualTo(failed);
        assertThat(checkout.checkout(user, UUID.randomUUID().toString(), intent(request.cartVersion(), true)).status()).isEqualTo("CONFIRMED");
    }

    @Test void cancellationIsIdempotentRestocksOnceAndStopsAtProcessing() {
        long user = account(), product = stocked(user, 5);
        var confirmed = checkout.checkout(user, "cancel-one", intent(carts.set(user, product, 2).version(), true));
        var cancelled = orders.cancel(confirmed.id(), user);
        assertThat(cancelled.status()).isEqualTo("CANCELLED");
        assertThat(cancelled.paymentStatus()).isEqualTo("REFUNDED");
        assertThat(orders.cancel(confirmed.id(), user)).isEqualTo(cancelled);
        assertThat(inventory.get(product).onHand()).isEqualTo(5);
        var second = checkout.checkout(user, "cancel-two", intent(carts.set(user, product, 1).version(), true));
        assertThatThrownBy(() -> orders.fulfil(second.id(), OrderService.Fulfilment.SHIPPED)).hasMessageContaining("Invalid order");
        orders.fulfil(second.id(), OrderService.Fulfilment.PROCESSING);
        assertThatThrownBy(() -> orders.cancel(second.id(), user)).hasMessageContaining("Only confirmed");
        orders.fulfil(second.id(), OrderService.Fulfilment.SHIPPED);
        assertThat(orders.fulfil(second.id(), OrderService.Fulfilment.DELIVERED).status()).isEqualTo("DELIVERED");
    }

    @Test void cartAndOrderOwnershipAndCheckoutHeaderAreEnforced() throws Exception {
        var owner = auth.register(email(), "test-only-password");
        String other = customer();
        long product = stocked(owner.id(), 5);
        mvc.perform(put("/api/v1/cart/items/" + product).header("Authorization", "Bearer " + owner.accessToken())
                .contentType("application/json").content("{\"quantity\":0}"))
                .andExpect(status().isBadRequest());
        var request = intent(carts.set(owner.id(), product, 1).version(), true);
        mvc.perform(post("/api/v1/checkout").header("Authorization", "Bearer " + owner.accessToken())
                .contentType("application/json").content(json.writeValueAsString(request))).andExpect(status().isBadRequest());
        var order = checkout.checkout(owner.id(), "owned", request);
        mvc.perform(get("/api/v1/orders/" + order.id()).header("Authorization", "Bearer " + other)).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/orders/" + order.id() + "/cancel").header("Authorization", "Bearer " + other)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/cart").header("Authorization", "Bearer " + other)).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(put("/api/v1/admin/orders/" + order.id() + "/status").header("Authorization", "Bearer " + other)
                .contentType("application/json").content("{\"status\":\"PROCESSING\"}")).andExpect(status().isForbidden());
    }

    @Test void inProgressCheckoutHasBoundedLockWaitAndRetryWorks() throws Exception {
        long user = account(), product = stocked(user, 1);
        var request = intent(carts.set(user, product, 1).version(), true);
        var locked = new CountDownLatch(1); var release = new CountDownLatch(1);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var hold = pool.submit(() -> transaction.executeWithoutResult(tx -> {
                carts.lock(user); locked.countDown();
                try { if (!release.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("Test lock wait exceeded"); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new RuntimeException(e); }
            }));
            assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
            try { assertThatThrownBy(() -> checkout.checkout(user, "in-progress", request)).isInstanceOf(org.springframework.dao.PessimisticLockingFailureException.class); }
            finally { release.countDown(); }
            hold.get(5, TimeUnit.SECONDS);
        }
        assertThat(checkout.checkout(user, "in-progress", request).status()).isEqualTo("CONFIRMED");
    }

    @Test void categoriesFiltersPaginationAndLengthsMatchTheSchema() throws Exception {
        String token = admin(), slug = "category-" + UUID.randomUUID();
        var categoryResult = mvc.perform(post("/api/v1/categories").header("Authorization", "Bearer " + token).contentType("application/json")
                .content(json.writeValueAsString(Map.of("name", "Test category", "slug", slug))))
                .andExpect(status().isCreated()).andReturn();
        long category = json.readTree(categoryResult.getResponse().getContentAsString()).get("id").asLong();
        mvc.perform(get("/api/v1/categories/" + category)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/categories").header("Authorization", "Bearer " + token).contentType("application/json")
                .content(json.writeValueAsString(Map.of("name", "Duplicate", "slug", slug)))).andExpect(status().isConflict());
        products.createProduct(new CreateProductRequest("Matching Lamp", "FILTER-"+UUID.randomUUID(), new BigDecimal("12.50"), category));
        products.createProduct(new CreateProductRequest("Matching Chair", "FILTER-"+UUID.randomUUID(), new BigDecimal("20.00"), category));
        products.createProduct(new CreateProductRequest("Other", "FILTER-"+UUID.randomUUID(), new BigDecimal("30.00"), category));
        mvc.perform(get("/api/v1/products").param("search","Matching").param("categoryId",Long.toString(category))
                .param("minPrice","10").param("maxPrice","25").param("sort","-price").param("size","1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.totalPages").value(2)).andExpect(jsonPath("$.content[0].name").value("Matching Chair"));
        mvc.perform(get("/api/v1/products").param("search","Matching").param("categoryId",Long.toString(category))
                .param("sort","-price").param("size","1").param("page","1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content[0].name").value("Matching Lamp"));
        mvc.perform(get("/api/v1/products").param("search","%").param("categoryId",Long.toString(category)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get("/api/v1/products?page=2147483647")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/products").header("Authorization", "Bearer " + token).contentType("application/json")
                .content(json.writeValueAsString(new CreateProductRequest("a".repeat(201), "s".repeat(101), new BigDecimal("1.111"), category))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fieldErrors.name").exists())
                .andExpect(jsonPath("$.fieldErrors.sku").exists()).andExpect(jsonPath("$.fieldErrors.price").exists());
    }

    @Test void staleCartAndKeyScopingAndUnexpectedRollbackAreSafe() {
        long first = account(), second = account(), product = stocked(first, 10);
        long stale = carts.set(first, product, 1).version();
        long current = carts.set(first, product, 2).version();
        assertThatThrownBy(() -> checkout.checkout(first, "versioned", intent(stale, true))).hasMessageContaining("Cart changed");
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            checkout.checkout(first, "rollback", intent(current, true));
            throw new IllegalStateException("Injected failure before commit");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(inventory.get(product).onHand()).isEqualTo(10);
        assertThat(jdbc.sql("select count(*) from orders where customer_id=?").param(first).query(Long.class).single()).isZero();
        var a = checkout.checkout(first, "shared", intent(current, true));
        var b = checkout.checkout(second, "shared", intent(carts.set(second, product, 1).version(), true));
        assertThat(a.id()).isNotEqualTo(b.id());
        assertThat(inventory.get(product).onHand()).isEqualTo(7);
        assertThatThrownBy(() -> inventory.adjust(product, -8, "Too much removal", first)).hasMessageContaining("Adjustment would");
        assertThatThrownBy(() -> orders.cancel(a.id(), second)).hasMessageContaining("Order not found");
    }

    @Test void tokenExpiryCorsAndLongUtf8PasswordsFailSafely() throws Exception {
        var encoder = org.springframework.security.oauth2.jwt.NimbusJwtEncoder.withSecretKey(
                new javax.crypto.spec.SecretKeySpec(Base64.getDecoder().decode(secret), "HmacSHA256")).build();
        var now = java.time.Instant.now();
        var claims = org.springframework.security.oauth2.jwt.JwtClaimsSet.builder().issuer("commerceflow").subject("1")
                .issuedAt(now.minusSeconds(7200)).expiresAt(now.minusSeconds(3600)).claim("roles",List.of("ADMIN")).build();
        String expired = encoder.encode(org.springframework.security.oauth2.jwt.JwtEncoderParameters.from(
                org.springframework.security.oauth2.jwt.JwsHeader.with(org.springframework.security.oauth2.jose.jws.MacAlgorithm.HS256).build(), claims)).getTokenValue();
        mvc.perform(get("/api/v1/admin/products").header("Authorization","Bearer " + expired)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.status").value(401));
        mvc.perform(options("/api/v1/products").header("Origin","https://untrusted.example").header("Access-Control-Request-Method","POST"))
                .andExpect(status().isForbidden()).andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
        mvc.perform(options("/api/v1/products").header("Origin","http://localhost:5173").header("Access-Control-Request-Method","GET"))
                .andExpect(status().isOk()).andExpect(header().string("Access-Control-Allow-Origin","http://localhost:5173"));
        mvc.perform(post("/api/v1/auth/login").contentType("application/json").content(json.writeValueAsString(Map.of("email",email(),"password","é".repeat(60)))))
                .andExpect(status().isUnauthorized());
        mvc.perform(put("/api/v1/auth/login")).andExpect(status().isMethodNotAllowed()).andExpect(jsonPath("$.status").value(405));
    }
}
