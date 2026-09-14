package com.siva.commerceflow;

import com.siva.commerceflow.auth.*;
import com.siva.commerceflow.catalog.*;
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
@AutoConfigureMockMvc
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

    String email() { return UUID.randomUUID() + "@example.test"; }
    String customer() { return auth.register(email(), "test-only-password").accessToken(); }
    String admin() {
        String email = email();
        auth.provision(email, "test-only-password", Account.Role.ADMIN);
        return auth.login(email, "test-only-password").accessToken();
    }
    CreateProductRequest productRequest(String sku) { return new CreateProductRequest("Test product", sku, new BigDecimal("19.95"), null); }

    @Test void contextLoadsAndMigrationsApplyOnFreshPostgres() {
        assertThat(jdbc.sql("select count(*) from flyway_schema_history where success").query(Long.class).single()).isEqualTo(2);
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
}
