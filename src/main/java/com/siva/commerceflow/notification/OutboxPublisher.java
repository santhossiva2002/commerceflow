package com.siva.commerceflow.notification;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty(name = "app.messaging.enabled", havingValue = "true", matchIfMissing = true)
public class OutboxPublisher {
    private final JdbcClient jdbc;
    private final KafkaTemplate<String, String> kafka;
    private record Pending(UUID eventId, UUID aggregateId, String payload, int attempts) {}
    public OutboxPublisher(JdbcClient jdbc, KafkaTemplate<String, String> kafka) { this.jdbc = jdbc; this.kafka = kafka; }

    @Transactional
    public boolean publishNext() {
        var next = jdbc.sql("""
                select event_id,aggregate_id,payload,attempts from outbox
                where published_at is null and dead=false and next_attempt_at<=current_timestamp
                order by created_at,event_id limit 1 for update skip locked
                """).query(Pending.class).optional();
        if (next.isEmpty()) return false;
        var event = next.get();
        try {
            kafka.send(MessagingConfig.TOPIC, event.aggregateId().toString(), event.payload()).get(12, TimeUnit.SECONDS);
            // A crash after broker ACK but before this DB commit causes a duplicate on recovery.
            jdbc.sql("update outbox set published_at=current_timestamp where event_id=?").param(event.eventId()).update();
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            int attempts = event.attempts() + 1;
            jdbc.sql("update outbox set attempts=?,dead=?,next_attempt_at=current_timestamp+make_interval(secs => ?) where event_id=?")
                    .params(attempts, attempts >= 5, Math.min(300, 1 << attempts), event.eventId()).update();
            LoggerFactory.getLogger(getClass()).warn("Outbox publication deferred eventId={} attempt={}", event.eventId(), attempts);
        }
        return true;
    }
}
