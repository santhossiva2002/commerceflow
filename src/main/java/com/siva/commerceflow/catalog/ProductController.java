package com.siva.commerceflow.catalog;
import com.siva.commerceflow.common.api.PageResponse;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.net.URI;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/products")
public class ProductController {
    private final ProductService products;
    private final ProductDetailReader details;
    public ProductController(ProductService products, ProductDetailReader details) { this.products = products; this.details = details; }
    @GetMapping
    public PageResponse<ProductResponse> list(@RequestParam(defaultValue = "") String search,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) BigDecimal minPrice, @RequestParam(required = false) BigDecimal maxPrice,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "id") String sort) {
        return products.browse(search, categoryId, minPrice, maxPrice, page, size, sort, false);
    }
    @GetMapping("/{id}") public ProductResponse detail(@PathVariable Long id) { return details.get(id); }
    @PostMapping
    public ResponseEntity<ProductResponse> create(@Valid @RequestBody CreateProductRequest request) {
        var product = products.createProduct(request);
        return ResponseEntity.created(URI.create("/api/v1/products/" + product.id())).body(product);
    }
    @PutMapping("/{id}")
    public ProductResponse update(@PathVariable Long id, @Valid @RequestBody CreateProductRequest request) {
        return products.update(id, request);
    }
    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deactivate(@PathVariable Long id) { products.deactivate(id); }
}
