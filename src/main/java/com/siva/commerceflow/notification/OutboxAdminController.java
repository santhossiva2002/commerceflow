package com.siva.commerceflow.notification;
import java.util.*;
import org.springframework.http.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/admin/outbox")
public class OutboxAdminController {
    private final JdbcClient jdbc;
    public OutboxAdminController(JdbcClient jdbc) { this.jdbc = jdbc; }
    public record Status(UUID eventId, UUID aggregateId, int attempts, boolean dead) {}
    @GetMapping
    public List<Status> pending() {
        return jdbc.sql("select event_id,aggregate_id,attempts,dead from outbox where published_at is null order by created_at limit 100").query(Status.class).list();
    }
    @PostMapping("/{id}/retry") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void retry(@PathVariable UUID id) {
        int count = jdbc.sql("update outbox set attempts=0,dead=false,next_attempt_at=current_timestamp where event_id=? and published_at is null")
                .param(id).update();
        if (count != 1) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Pending outbox event not found");
    }
}
