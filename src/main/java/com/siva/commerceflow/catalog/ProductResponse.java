package com.siva.commerceflow.catalog;
import java.math.BigDecimal;
import java.time.Instant;
public record ProductResponse(Long id, String name, String sku, BigDecimal price,
        Long categoryId, boolean active, Instant createdAt, Instant updatedAt, int availableQuantity) {
    public static ProductResponse from(Product p, int availableQuantity) {
        return new ProductResponse(p.getId(), p.getName(), p.getSku(), p.getPrice(),
            p.getCategory().getId(), p.isActive(), p.getCreatedAt(), p.getUpdatedAt(), availableQuantity);
    }
    public ProductResponse withAvailableQuantity(int quantity) {
        return new ProductResponse(id, name, sku, price, categoryId, active, createdAt, updatedAt, quantity);
    }
}
