package com.siva.commerceflow.cart;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/cart")
public class CartController {
    private final CartService carts;
    public CartController(CartService carts) { this.carts = carts; }
    public record Quantity(@NotNull @Min(1) @Max(99) Integer quantity) {}
    @GetMapping public CartService.Cart get(@AuthenticationPrincipal Jwt jwt) { return carts.get(Long.parseLong(jwt.getSubject())); }
    @PutMapping("/items/{productId}")
    public CartService.Cart set(@AuthenticationPrincipal Jwt jwt, @PathVariable long productId, @Valid @RequestBody Quantity request) {
        return carts.set(Long.parseLong(jwt.getSubject()), productId, request.quantity());
    }
    @DeleteMapping("/items/{productId}")
    public CartService.Cart remove(@AuthenticationPrincipal Jwt jwt, @PathVariable long productId) {
        return carts.remove(Long.parseLong(jwt.getSubject()), productId);
    }
}
