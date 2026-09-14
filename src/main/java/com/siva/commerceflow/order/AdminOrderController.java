package com.siva.commerceflow.order;
import com.siva.commerceflow.common.api.PageResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/orders")
public class AdminOrderController {
    private final OrderService orders;
    public AdminOrderController(OrderService orders) { this.orders = orders; }
    public record Transition(@NotNull OrderService.Fulfilment status) {}
    @GetMapping public PageResponse<OrderService.Summary> list(@RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="20") int size) { return orders.list(0, true, page, size); }
    @GetMapping("/{id}") public OrderService.Detail detail(@PathVariable UUID id) { return orders.detail(id, 0, true); }
    @PutMapping("/{id}/status")
    public OrderService.Detail fulfil(@PathVariable UUID id, @Valid @RequestBody Transition request) {
        return orders.fulfil(id, request.status());
    }
}
