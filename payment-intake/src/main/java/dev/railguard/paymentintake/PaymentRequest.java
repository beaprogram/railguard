package dev.railguard.paymentintake;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "payment_requests")
class PaymentRequest {
    @Id
    String paymentId;
    String idempotencyKey;
    String payloadHash;
    String customerId;
    BigDecimal amount;
    LocalDateTime createdAt;
    LocalDateTime updatedAt;
    String state;
    @Version
    long version;
}
