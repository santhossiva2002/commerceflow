package com.siva.commerceflow.notification;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.*;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "app.messaging.enabled", havingValue = "true", matchIfMissing = true)
public class MessagingConfig {
    public static final String TOPIC = "commerceflow.orders.v1";
    public static final String DLT = "commerceflow.orders.v1.DLT";
    @Bean NewTopic orderEvents() { return TopicBuilder.name(TOPIC).partitions(3).replicas(1).build(); }
    @Bean NewTopic deadLetters() { return TopicBuilder.name(DLT).partitions(3).replicas(1).build(); }
    @Bean DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> kafka) {
        var recoverer = new DeadLetterPublishingRecoverer(kafka, (record, ex) -> new TopicPartition(DLT, record.partition()));
        recoverer.setFailIfSendResultIsError(true);
        var handler = new DefaultErrorHandler(recoverer, new FixedBackOff(500, 2));
        // Three attempts; if DLT publication fails the original offset is not discarded.
        handler.setResetStateOnRecoveryFailure(false);
        return handler;
    }
}
