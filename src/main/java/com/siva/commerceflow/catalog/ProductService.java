package com.siva.commerceflow.catalog;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class ProductService {

    private final Map<Long, ProductResponse> products =
            new ConcurrentHashMap<>();

    private final AtomicLong nextId = new AtomicLong(3);

    public ProductService() {
        products.put(1L, new ProductResponse(
                1L, "Mechanical Keyboard", "KEYBOARD-001",
                new BigDecimal("2499.00")
        ));

        products.put(2L, new ProductResponse(
                2L, "Wireless Mouse", "MOUSE-001",
                new BigDecimal("799.00")
        ));
    }

    public List<ProductResponse> getProducts() {
        return products.values().stream()
                .sorted(Comparator.comparing(ProductResponse::id))
                .toList();
    }

    public ProductResponse getProductById(Long id) {
        ProductResponse product = products.get(id);

        if (product == null) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "Product not found"
            );
        }

        return product;
    }

    public synchronized ProductResponse createProduct(
            CreateProductRequest request
    ) {
        String sku = request.sku().strip().toUpperCase(Locale.ROOT);

        boolean skuExists = products.values().stream()
                .anyMatch(product -> product.sku().equals(sku));

        if (skuExists) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "SKU already exists"
            );
        }

        Long id = nextId.getAndIncrement();

        ProductResponse product = new ProductResponse(
                id,
                request.name().strip(),
                sku,
                request.price()
        );

        products.put(id, product);
        return product;
    }
}