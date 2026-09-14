package com.siva.commerceflow.order;
import com.siva.commerceflow.common.api.PageResponse;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class OrderController {
    private final OrderService orders;
    private final CheckoutService checkout;
    public OrderController(OrderService orders, CheckoutService checkout) { this.orders = orders; this.checkout = checkout; }
    @PostMapping("/checkout")
    public ResponseEntity<OrderService.Detail> checkout(@AuthenticationPrincipal Jwt jwt,
            @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody CheckoutService.Request request) {
        var result = checkout.checkout(Long.parseLong(jwt.getSubject()), key, request);
        return ResponseEntity.created(URI.create("/api/v1/orders/" + result.id())).body(result);
    }
    @GetMapping("/orders")
    public PageResponse<OrderService.Summary> list(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size) {
        return orders.list(Long.parseLong(jwt.getSubject()), false, page, size);
    }
    @GetMapping("/orders/{id}")
    public OrderService.Detail detail(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return orders.detail(id, Long.parseLong(jwt.getSubject()), false);
    }
    @PostMapping("/orders/{id}/cancel")
    public OrderService.Detail cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return orders.cancel(id, Long.parseLong(jwt.getSubject()));
    }
}
