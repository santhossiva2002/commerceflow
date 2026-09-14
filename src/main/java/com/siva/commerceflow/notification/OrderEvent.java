package com.siva.commerceflow.notification;
import java.time.Instant;
import java.util.UUID;

public record OrderEvent(int version, UUID eventId, String type, UUID orderId, long customerId, Instant occurredAt) {}
