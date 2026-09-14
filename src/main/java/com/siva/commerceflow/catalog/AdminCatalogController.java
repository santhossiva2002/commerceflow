package com.siva.commerceflow.catalog;
import com.siva.commerceflow.common.api.PageResponse;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/v1/admin/products")
public class AdminCatalogController {
    private final ProductService products;
    public AdminCatalogController(ProductService products) { this.products = products; }
    @GetMapping
    public PageResponse<ProductResponse> list(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return products.browse("", null, null, null, page, size, "id", true);
    }
}