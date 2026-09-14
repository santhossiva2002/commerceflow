package com.siva.commerceflow.notification;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = {"app.messaging.enabled", "app.outbox.scheduling-enabled"}, havingValue = "true", matchIfMissing = true)
public class OutboxScheduler {
    private final OutboxPublisher publisher;
    public OutboxScheduler(OutboxPublisher publisher) { this.publisher = publisher; }
    @Scheduled(fixedDelayString = "${app.outbox.delay-ms:1000}")
    public void publishBatch() {
        for (int i = 0; i < 10 && !Thread.currentThread().isInterrupted(); i++) if (!publisher.publishNext()) break;
    }
}
