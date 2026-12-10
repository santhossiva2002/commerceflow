package com.siva.commerceflow.inventory;

import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class InventoryService {
    private final JdbcClient jdbc;
    public InventoryService(JdbcClient jdbc) { this.jdbc = jdbc; }
    public record Stock(long productId, int onHand, int reserved, int available) {}
    public Stock get(long id) {
        return jdbc.sql("select product_id,on_hand,reserved,on_hand-reserved available from inventory where product_id=?")
                .param(id).query(Stock.class).optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Inventory not found"));
    }
    public Map<Long, Integer> availableQuantities(Collection<Long> productIds) {
        if (productIds.isEmpty()) return Map.of();
        var quantities = new HashMap<Long, Integer>();
        jdbc.sql("select product_id,on_hand,reserved,on_hand-reserved available from inventory where product_id in (:ids)")
                .param("ids", productIds).query(Stock.class).list()
                .forEach(stock -> quantities.put(stock.productId(), stock.available()));
        return quantities;
    }
    @Transactional
    public Stock adjust(long productId, int delta, String reason, long actorId) {
        if (delta == 0 || delta < -1000000 || delta > 1000000 || reason == null || reason.isBlank() || reason.length() > 200)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Provide a nonzero adjustment and an audit reason");
        lock(productId);
        int changed = jdbc.sql("update inventory set on_hand=on_hand+? where product_id=? and on_hand::bigint+? between reserved and 1000000000")
                .params(delta, productId, delta).update();
        if (changed != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "Adjustment would remove reserved stock or exceed stock limits");
        audit(productId, null, actorId, "ADJUST", delta, reason.strip());
        return get(productId);
    }
    public void lock(long productId) {
        jdbc.sql("set local lock_timeout = '3s'").update();
        jdbc.sql("select product_id from inventory where product_id=? for update").param(productId).query(Long.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Inventory not found"));
    }
    public void reserve(long productId, int quantity, UUID orderId, long customerId) {
        int changed = jdbc.sql("update inventory set reserved=reserved+? where product_id=? and on_hand-reserved>=?")
                .params(quantity, productId, quantity).update();
        if (changed != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "Insufficient stock for product " + productId);
        audit(productId, orderId, customerId, "RESERVE", quantity, "Checkout reservation");
    }
    public void finish(long productId, int quantity, UUID orderId, long customerId, boolean success) {
        if (success) jdbc.sql("update inventory set on_hand=on_hand-?,reserved=reserved-? where product_id=?")
                .params(quantity, quantity, productId).update();
        else jdbc.sql("update inventory set reserved=reserved-? where product_id=?").params(quantity, productId).update();
        audit(productId, orderId, customerId, success ? "COMMIT" : "RELEASE", quantity,
                success ? "Simulated payment succeeded" : "Simulated payment failed");
    }
    public void restock(long productId, int quantity, UUID orderId, long customerId) {
        jdbc.sql("update inventory set on_hand=on_hand+? where product_id=?").params(quantity, productId).update();
        audit(productId, orderId, customerId, "RESTOCK", quantity, "Confirmed order cancelled");
    }
    private void audit(long productId, UUID orderId, long actorId, String action, int quantity, String reason) {
        jdbc.sql("insert into inventory_audit(product_id,order_id,actor_id,action,quantity,reason) values (?,?,?,?,?,?)")
                .param(productId).param(orderId).param(actorId).param(action).param(quantity).param(reason).update();
    }
}
