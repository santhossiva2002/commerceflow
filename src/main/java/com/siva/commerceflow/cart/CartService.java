package com.siva.commerceflow.cart;

import com.siva.commerceflow.catalog.ProductService;
import com.siva.commerceflow.inventory.InventoryService;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class CartService {
    private final JdbcClient jdbc;
    private final InventoryService inventory;
    public CartService(JdbcClient jdbc, InventoryService inventory) { this.jdbc = jdbc; this.inventory = inventory; }
    public record Item(Long productId, String name, String sku, BigDecimal price, int quantity, boolean active, int availableQuantity) {
        public BigDecimal subtotal() { return price.multiply(BigDecimal.valueOf(quantity)); }
    }
    public record Cart(long version, List<Item> items, BigDecimal total, String currency) {}

    // All cart mutations and checkout serialize on the same PostgreSQL row.
    public long lock(long customerId) {
        jdbc.sql("set local lock_timeout = '3s'").update();
        return jdbc.sql("select version from carts where customer_id=? for update").param(customerId)
                .query(Long.class).optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Account unavailable"));
    }
    @Transactional
    public Cart get(long customerId) { long version = lock(customerId); return snapshot(customerId, version); }

    @Transactional
    public Cart set(long customerId, long productId, int quantity) {
        if (quantity < 1 || quantity > 99) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Quantity must be between 1 and 99");
        long version = lock(customerId);
        // Match checkout's lock order: cart, product, inventory. A cart never reserves stock.
        boolean active = jdbc.sql("select active from products where id=? for update").param(productId)
                .query(Boolean.class).optional().orElseThrow(ProductService::notFound);
        int current = jdbc.sql("select quantity from cart_items where customer_id=? and product_id=?")
                .params(customerId, productId).query(Integer.class).optional().orElse(0);
        if (quantity == current) return snapshot(customerId, version);
        // Existing items can always be reduced, even after stock drops or deactivation.
        if (quantity > current) {
            if (!active) throw ProductService.notFound();
            inventory.lock(productId);
            int available = inventory.get(productId).available();
            if (quantity > available) throw new ResponseStatusException(HttpStatus.CONFLICT,
                    available == 0 ? "Out of stock." : "Only " + available + " left.");
        }
        long count = jdbc.sql("select count(*) from cart_items where customer_id=? and product_id<>?")
                .params(customerId, productId).query(Long.class).single();
        if (count >= 50) throw new ResponseStatusException(HttpStatus.CONFLICT, "Cart is limited to 50 products");
        jdbc.sql("insert into cart_items(customer_id,product_id,quantity) values (?,?,?) on conflict(customer_id,product_id) do update set quantity=excluded.quantity")
                .params(customerId, productId, quantity).update();
        increment(customerId);
        return snapshot(customerId, version + 1);
    }
    @Transactional
    public Cart remove(long customerId, long productId) {
        long version = lock(customerId);
        int removed = jdbc.sql("delete from cart_items where customer_id=? and product_id=?").params(customerId, productId).update();
        if (removed > 0) { increment(customerId); version++; }
        return snapshot(customerId, version);
    }
    public List<Item> items(long customerId) {
        return jdbc.sql("""
                select p.id product_id,p.name,p.sku,p.price,c.quantity,p.active,i.on_hand-i.reserved available_quantity
                from cart_items c join products p on p.id=c.product_id
                join inventory i on i.product_id=p.id
                where c.customer_id=? order by p.id
                """).param(customerId).query(Item.class).list();
    }
    public void clear(long customerId) {
        jdbc.sql("delete from cart_items where customer_id=?").param(customerId).update();
        increment(customerId);
    }
    private void increment(long customerId) {
        jdbc.sql("update carts set version=version+1 where customer_id=?").param(customerId).update();
    }
    private Cart snapshot(long customerId, long version) {
        var items = items(customerId);
        return new Cart(version, items, items.stream().map(Item::subtotal).reduce(BigDecimal.ZERO, BigDecimal::add), "INR");
    }
}
