package com.siva.commerceflow.order;

import com.siva.commerceflow.cart.CartService;
import com.siva.commerceflow.common.api.PageResponse;
import com.siva.commerceflow.inventory.InventoryService;
import com.siva.commerceflow.payment.SimulatedPaymentService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OrderService {
    private final JdbcClient jdbc;
    private final CartService carts;
    private final InventoryService inventory;
    private final SimulatedPaymentService payments;
    public OrderService(JdbcClient jdbc, CartService carts, InventoryService inventory, SimulatedPaymentService payments) {
        this.jdbc = jdbc; this.carts = carts; this.inventory = inventory; this.payments = payments;
    }
    public record Item(long productId, String name, String sku, BigDecimal unitPrice, int quantity) {}
    public record History(String status, String reason, Instant createdAt) {}
    public record Summary(UUID id, String status, BigDecimal total, String currency, Instant createdAt) {}
    public record Detail(UUID id, String status, BigDecimal total, String currency, Instant createdAt,
                         List<Item> items, List<History> history, String paymentStatus) {}
    public enum Fulfilment { PROCESSING, SHIPPED, DELIVERED }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Detail detail(UUID id, long customerId, boolean administrator) {
        var summary = jdbc.sql("select id,status,total,currency,created_at from orders where id=? and (? or customer_id=?)")
                .params(id, administrator, customerId).query((rs, n) -> new Summary(rs.getObject("id", UUID.class),
                        rs.getString("status"), rs.getBigDecimal("total"), rs.getString("currency"), rs.getTimestamp("created_at").toInstant()))
                .optional().orElseThrow(OrderService::notFound);
        return new Detail(summary.id(), summary.status(), summary.total(), summary.currency(), summary.createdAt(), items(id),
                jdbc.sql("select status,reason,created_at from order_history where order_id=? order by id").param(id)
                        .query((rs, n) -> new History(rs.getString(1), rs.getString(2), rs.getTimestamp(3).toInstant())).list(),
                jdbc.sql("select status from payments where order_id=?").param(id).query(String.class).optional().orElse("PENDING"));
    }
    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public PageResponse<Summary> list(long customerId, boolean administrator, int page, int size) {
        if (page < 0 || page > 10000 || size < 1 || size > 100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pagination");
        long total = jdbc.sql("select count(*) from orders where (? or customer_id=?)").params(administrator, customerId).query(Long.class).single();
        var result = jdbc.sql("select id,status,total,currency,created_at from orders where (? or customer_id=?) order by created_at desc,id limit ? offset ?")
                .params(administrator, customerId, size, (long) page * size)
                .query((rs, n) -> new Summary(rs.getObject("id", UUID.class), rs.getString("status"),
                        rs.getBigDecimal("total"), rs.getString("currency"), rs.getTimestamp("created_at").toInstant())).list();
        return new PageResponse<>(result, page, size, total, (int) Math.ceil((double) total / size));
    }
    @Transactional
    public Detail cancel(UUID id, long customerId) {
        carts.lock(customerId);
        String status = jdbc.sql("select status from orders where id=? and customer_id=? for update")
                .params(id, customerId).query(String.class).optional().orElseThrow(OrderService::notFound);
        if (status.equals("CANCELLED")) return detail(id, customerId, false);
        if (!status.equals("CONFIRMED")) throw new ResponseStatusException(HttpStatus.CONFLICT, "Only confirmed, unprocessed orders can be cancelled");
        var items = items(id);
        items.forEach(item -> inventory.lock(item.productId()));
        items.forEach(item -> inventory.restock(item.productId(), item.quantity(), id, customerId));
        payments.refund(id);
        transition(id, "CANCELLED", "Customer cancelled before processing; simulated refund");
        return detail(id, customerId, false);
    }
    @Transactional
    public Detail fulfil(UUID id, Fulfilment next) {
        jdbc.sql("set local lock_timeout = '3s'").update();
        String status = jdbc.sql("select status from orders where id=? for update").param(id).query(String.class).optional().orElseThrow(OrderService::notFound);
        String expected = switch (next) { case PROCESSING -> "CONFIRMED"; case SHIPPED -> "PROCESSING"; case DELIVERED -> "SHIPPED"; };
        if (!status.equals(expected)) throw new ResponseStatusException(HttpStatus.CONFLICT, "Invalid order status transition");
        transition(id, next.name(), "Administrator fulfilment");
        return detail(id, 0, true);
    }
    public void transition(UUID id, String status, String reason) {
        jdbc.sql("update orders set status=?,updated_at=current_timestamp where id=?").params(status, id).update();
        jdbc.sql("insert into order_history(order_id,status,reason) values (?,?,?)").params(id, status, reason).update();
    }
    public List<Item> items(UUID orderId) {
        return jdbc.sql("select product_id,name,sku,unit_price,quantity from order_items where order_id=? order by product_id")
                .param(orderId).query(Item.class).list();
    }
    private static ResponseStatusException notFound() { return new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found"); }
}
