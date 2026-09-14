package com.siva.commerceflow.notification;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import tools.jackson.databind.ObjectMapper;

@Service
public class OutboxWriter {
    private final JdbcClient jdbc;
    private final ObjectMapper json;
    public OutboxWriter(JdbcClient jdbc, ObjectMapper json) { this.jdbc = jdbc; this.json = json; }
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(UUID orderId, long customerId, boolean confirmed) {
        var event = new OrderEvent(1, UUID.randomUUID(), confirmed ? "order-confirmed.v1" : "payment-failed.v1",
                orderId, customerId, Instant.now());
        jdbc.sql("insert into outbox(event_id,aggregate_id,event_type,payload) values (?,?,?,?)")
                .params(event.eventId(), orderId, event.type(), json.writeValueAsString(event)).update();
    }
}
