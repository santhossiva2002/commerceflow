package com.siva.commerceflow.catalog;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/v1/admin/cache")
public class CacheAdminController {
    private final ProductDetailReader cache;
    public CacheAdminController(ProductDetailReader cache) { this.cache = cache; }
    @GetMapping("/stats") public Map<String, Double> stats() { return cache.statistics(); }
}
