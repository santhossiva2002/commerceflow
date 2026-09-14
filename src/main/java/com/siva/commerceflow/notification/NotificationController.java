package com.siva.commerceflow.notification;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {
    private final JdbcClient jdbc;
    public NotificationController(JdbcClient jdbc) { this.jdbc = jdbc; }
    public record Notification(UUID eventId, UUID orderId, String type, String message, Instant createdAt) {}
    @GetMapping
    public List<Notification> list(@AuthenticationPrincipal Jwt jwt) {
        return jdbc.sql("select event_id,order_id,type,message,created_at from notifications where customer_id=? order by created_at desc,event_id limit 100")
                .param(Long.parseLong(jwt.getSubject())).query((rs, n) -> new Notification(
                        rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4), rs.getTimestamp(5).toInstant())).list();
    }
}
