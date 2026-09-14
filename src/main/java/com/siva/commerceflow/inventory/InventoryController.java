package com.siva.commerceflow.inventory;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/inventory")
public class InventoryController {
    private final InventoryService inventory;
    public InventoryController(InventoryService inventory) { this.inventory = inventory; }
    public record Adjustment(@NotNull @Min(-1000000) @Max(1000000) Integer delta, @NotBlank @Size(max=200) String reason) {}
    @GetMapping("/{productId}") public InventoryService.Stock get(@PathVariable long productId) { return inventory.get(productId); }
    @PostMapping("/{productId}/adjustments")
    public InventoryService.Stock adjust(@PathVariable long productId, @Valid @RequestBody Adjustment request, @AuthenticationPrincipal Jwt jwt) {
        return inventory.adjust(productId, request.delta(), request.reason(), Long.parseLong(jwt.getSubject()));
    }
}
