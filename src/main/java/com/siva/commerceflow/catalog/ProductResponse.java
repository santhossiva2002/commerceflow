package com.siva.commerceflow.catalog;
import java.math.BigDecimal;
import java.time.Instant;
public record ProductResponse(Long id, String name, String sku, BigDecimal price,
        Long categoryId, boolean active, Instant createdAt, Instant updatedAt) {
    public static ProductResponse from(Product p) {
        return new ProductResponse(p.getId(), p.getName(), p.getSku(), p.getPrice(),
            p.getCategory().getId(), p.isActive(), p.getCreatedAt(), p.getUpdatedAt());
    }
}