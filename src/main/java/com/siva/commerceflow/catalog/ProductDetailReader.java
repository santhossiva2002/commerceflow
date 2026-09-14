package com.siva.commerceflow.catalog;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.ObjectMapper;

@Service
public class ProductDetailReader {
    private final ProductService products;
    private final JdbcClient jdbc;
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final MeterRegistry metrics;
    private final boolean enabled;
    private final Duration ttl;
    private record Revision(long version, boolean active) {}

    public ProductDetailReader(ProductService products, JdbcClient jdbc, StringRedisTemplate redis, ObjectMapper json,
            MeterRegistry metrics, @Value("${app.cache.enabled:true}") boolean enabled,
            @Value("${app.cache.ttl-seconds:60}") long ttlSeconds) {
        this.products = products; this.jdbc = jdbc; this.redis = redis; this.json = json; this.metrics = metrics;
        this.enabled = enabled; this.ttl = Duration.ofSeconds(ttlSeconds);
    }
    public ProductResponse get(Long id) {
        if (!enabled) { count("bypass"); return products.getProductById(id); }
        // Small authoritative revision check prevents post-commit stale refill and hides inactive products
        // even if Redis eviction fails. A cache hit avoids the full JPA load, not all SQL.
        var revision = jdbc.sql("select version,active from products where id=?").param(id).query(Revision.class)
                .optional().filter(Revision::active).orElseThrow(ProductService::notFound);
        String key = key(id, revision.version());
        try {
            String cached = redis.opsForValue().get(key);
            if (cached != null) { var result = json.readValue(cached, ProductResponse.class); count("hit"); return result; }
        } catch (RuntimeException e) { count("error"); }
        count("miss");
        var product = products.getProductById(id);
        try { redis.opsForValue().set(key, json.writeValueAsString(product), ttl); }
        catch (RuntimeException e) { count("error"); }
        return product;
    }
    @TransactionalEventListener
    public void invalidate(ProductService.ProductChanged event) {
        if (!enabled) return;
        try { redis.delete(key(event.id(), event.previousVersion())); }
        catch (RuntimeException e) { count("error"); }
    }
    private String key(Long id, long version) { return "commerceflow:product:" + id + ":v" + version; }
    private void count(String result) { metrics.counter("commerceflow.cache.requests", "result", result).increment(); }
    public Map<String, Double> statistics() {
        var result = new java.util.TreeMap<String, Double>();
        for (String kind : java.util.List.of("hit", "miss", "error", "bypass")) {
            var counter = metrics.find("commerceflow.cache.requests").tag("result", kind).counter();
            result.put(kind, counter == null ? 0.0 : counter.count());
        }
        return result;
    }
}
