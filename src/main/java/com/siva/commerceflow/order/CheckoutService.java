package com.siva.commerceflow.order;

import com.siva.commerceflow.cart.CartService;
import com.siva.commerceflow.catalog.ProductRepository;
import com.siva.commerceflow.inventory.InventoryService;
import com.siva.commerceflow.notification.OutboxWriter;
import com.siva.commerceflow.payment.SimulatedPaymentService;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@Service
public class CheckoutService {
    private final JdbcClient jdbc;
    private final CartService carts;
    private final ProductRepository products;
    private final InventoryService inventory;
    private final SimulatedPaymentService payments;
    private final OrderService orders;
    private final OutboxWriter outbox;
    private final ObjectMapper json;
    public record Request(@NotNull @Min(0) Long cartVersion, @NotNull SimulatedPaymentService.Outcome paymentOutcome) {}
    private record Stored(String fingerprint, String outcome) {}

    public CheckoutService(JdbcClient jdbc, CartService carts, ProductRepository products, InventoryService inventory,
            SimulatedPaymentService payments, OrderService orders, OutboxWriter outbox, ObjectMapper json) {
        this.jdbc = jdbc; this.carts = carts; this.products = products; this.inventory = inventory;
        this.payments = payments; this.orders = orders; this.outbox = outbox; this.json = json;
    }

    @Transactional
    public OrderService.Detail checkout(long customerId, String key, Request request) {
        if (key == null || !key.matches("[A-Za-z0-9_-]{1,100}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Idempotency-Key must be 1–100 letters, digits, underscores or hyphens");
        long version = carts.lock(customerId);
        String fingerprint = fingerprint(request);
        var prior = jdbc.sql("select fingerprint,outcome from checkout_requests where customer_id=? and idempotency_key=?")
                .params(customerId, key).query(Stored.class).optional();
        if (prior.isPresent()) {
            if (!prior.get().fingerprint().equals(fingerprint))
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency-Key was already used for a different request");
            return json.readValue(prior.get().outcome(), OrderService.Detail.class);
        }
        if (version != request.cartVersion()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Cart changed; review it before checkout");
        var cartItems = carts.items(customerId); // Always ordered by product ID.
        if (cartItems.isEmpty()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Cart is empty");
        var snapshots = new ArrayList<OrderService.Item>();
        for (var item : cartItems) {
            var product = products.lockById(item.productId()).orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Product unavailable"));
            if (!product.isActive()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Product unavailable");
            snapshots.add(new OrderService.Item(product.getId(), product.getName(), product.getSku(), product.getPrice(), item.quantity()));
        }
        // All product locks first, then all inventory locks in the same ascending order.
        snapshots.forEach(item -> inventory.lock(item.productId()));
        BigDecimal total = snapshots.stream().map(item -> item.unitPrice().multiply(BigDecimal.valueOf(item.quantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        UUID orderId = UUID.randomUUID();
        jdbc.sql("insert into orders(id,customer_id,status,total) values (?,?,'PENDING_PAYMENT',?)").params(orderId, customerId, total).update();
        orders.transition(orderId, "PENDING_PAYMENT", "Checkout started");
        for (var item : snapshots) {
            jdbc.sql("insert into order_items(order_id,product_id,name,sku,unit_price,quantity) values (?,?,?,?,?,?)")
                    .params(orderId, item.productId(), item.name(), item.sku(), item.unitPrice(), item.quantity()).update();
            inventory.reserve(item.productId(), item.quantity(), orderId, customerId);
        }
        boolean success = payments.pay(orderId, total, request.paymentOutcome());
        snapshots.forEach(item -> inventory.finish(item.productId(), item.quantity(), orderId, customerId, success));
        orders.transition(orderId, success ? "CONFIRMED" : "PAYMENT_FAILED", success ? "Simulated payment succeeded" : "Simulated payment failed; stock released");
        outbox.append(orderId, customerId, success);
        if (success) carts.clear(customerId);
        var result = orders.detail(orderId, customerId, false);
        jdbc.sql("insert into checkout_requests(customer_id,idempotency_key,fingerprint,order_id,outcome) values (?,?,?,?,?)")
                .params(customerId, key, fingerprint, orderId, json.writeValueAsString(result)).update();
        return result;
    }
    private String fingerprint(Request request) {
        // Stable explicit intent, NOT a re-read of the mutable cart. Version identifies its snapshot.
        String canonical = "checkout.v1\n" + request.cartVersion() + "\n" + request.paymentOutcome().name();
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
