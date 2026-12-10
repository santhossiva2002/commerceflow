package com.siva.commerceflow.catalog;

import com.siva.commerceflow.common.api.PageResponse;
import com.siva.commerceflow.inventory.InventoryService;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.*;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class ProductService {
    private final ProductRepository products;
    private final CategoryRepository categories;
    private final ApplicationEventPublisher events;
    private final InventoryService inventory;
    public record ProductChanged(Long id, long previousVersion) {}
    public ProductService(ProductRepository products, CategoryRepository categories, ApplicationEventPublisher events, InventoryService inventory) {
        this.products = products; this.categories = categories; this.events = events; this.inventory = inventory;
    }
    public PageResponse<ProductResponse> browse(String search, Long categoryId, BigDecimal minPrice,
            BigDecimal maxPrice, int page, int size, String sort, boolean includeInactive) {
        if (page < 0 || page > 10000 || size < 1 || size > 100 || search.length() > 200 ||
                (minPrice != null && minPrice.signum() < 0) || (maxPrice != null && maxPrice.signum() < 0) ||
                (minPrice != null && maxPrice != null && minPrice.compareTo(maxPrice) > 0))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid catalogue filters or pagination");
        Sort ordering = switch (sort) {
            case "id" -> Sort.by("id");
            case "price" -> Sort.by("price").and(Sort.by("id"));
            case "-price" -> Sort.by(Sort.Direction.DESC, "price").and(Sort.by("id"));
            case "name" -> Sort.by("name").and(Sort.by("id"));
            case "-createdAt" -> Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by("id"));
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid sort");
        };
        Specification<Product> spec = (root, query, cb) -> {
            var predicates = new ArrayList<jakarta.persistence.criteria.Predicate>();
            if (!includeInactive) predicates.add(cb.isTrue(root.get("active")));
            if (categoryId != null) predicates.add(cb.equal(root.get("category").get("id"), categoryId));
            if (minPrice != null) predicates.add(cb.greaterThanOrEqualTo(root.get("price"), minPrice));
            if (maxPrice != null) predicates.add(cb.lessThanOrEqualTo(root.get("price"), maxPrice));
            if (!search.isBlank()) {
                String pattern = "%" + search.strip().toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
                predicates.add(cb.or(cb.like(cb.lower(root.get("name")), pattern, '!'), cb.like(cb.lower(root.get("sku")), pattern, '!')));
            }
            return cb.and(predicates.toArray(jakarta.persistence.criteria.Predicate[]::new));
        };
        var result = products.findAll(spec, PageRequest.of(page, size, ordering));
        var available = inventory.availableQuantities(result.getContent().stream().map(Product::getId).toList());
        return PageResponse.from(result.map(p -> ProductResponse.from(p, available.getOrDefault(p.getId(), 0))));
    }
    public ProductResponse getProductById(Long id) {
        return response(products.findById(id).filter(Product::isActive).orElseThrow(ProductService::notFound));
    }
    @Transactional
    public ProductResponse createProduct(CreateProductRequest request) {
        return response(products.saveAndFlush(new Product(request.name().strip(), normalizeSku(request.sku()),
                request.price(), category(request.categoryId()))));
    }
    @Transactional
    public ProductResponse update(Long id, CreateProductRequest request) {
        var product = products.lockById(id).orElseThrow(ProductService::notFound);
        long previousVersion = product.getVersion();
        product.update(request.name().strip(), normalizeSku(request.sku()), request.price(), category(request.categoryId()));
        products.flush();
        events.publishEvent(new ProductChanged(id, previousVersion));
        return response(product);
    }
    @Transactional
    public void deactivate(Long id) {
        var product = products.lockById(id).orElseThrow(ProductService::notFound);
        long previousVersion = product.getVersion();
        product.deactivate();
        products.flush();
        events.publishEvent(new ProductChanged(id, previousVersion));
    }
    private ProductResponse response(Product product) {
        return ProductResponse.from(product, inventory.get(product.getId()).available());
    }
    private Category category(Long id) {
        return (id == null ? categories.findBySlug("uncategorized") : categories.findById(id))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Category not found"));
    }
    private String normalizeSku(String sku) {
        String normalized = sku.strip().toUpperCase(Locale.ROOT);
        if (normalized.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "SKU must not be blank");
        return normalized;
    }
    public static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found");
    }
}
