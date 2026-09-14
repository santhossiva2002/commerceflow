package com.siva.commerceflow.notification;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
@ConditionalOnProperty(name = "app.messaging.enabled", havingValue = "true", matchIfMissing = true)
public class NotificationConsumer {
    private final JdbcClient jdbc;
    private final ObjectMapper json;
    public NotificationConsumer(JdbcClient jdbc, ObjectMapper json) { this.jdbc = jdbc; this.json = json; }

    @KafkaListener(topics = MessagingConfig.TOPIC)
    @Transactional
    public void accept(String payload) {
        OrderEvent event = json.readValue(payload, OrderEvent.class);
        if (event.version() != 1 || event.eventId() == null || event.orderId() == null || event.occurredAt() == null ||
                event.customerId() <= 0 || !java.util.Set.of("order-confirmed.v1", "payment-failed.v1").contains(event.type()))
            throw new IllegalArgumentException("Unsupported order event");
        if (jdbc.sql("select count(*) from orders where id=? and customer_id=?").params(event.orderId(), event.customerId())
                .query(Long.class).single() != 1) throw new IllegalArgumentException("Event order unavailable");
        // This one insert is BOTH the deduplication marker and the simulated notification.
        jdbc.sql("insert into notifications(event_id,customer_id,order_id,type,message) values (?,?,?,?,?) on conflict(event_id) do nothing")
                .params(event.eventId(), event.customerId(), event.orderId(), event.type(),
                        event.type().equals("order-confirmed.v1") ? "Your order is confirmed." : "Payment failed. Reserved stock was released.")
                .update();
    }
}
