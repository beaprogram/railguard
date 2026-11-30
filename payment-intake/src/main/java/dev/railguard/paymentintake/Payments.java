package dev.railguard.paymentintake;

import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Service
class Payments {
    private static final Set<String> OUTCOMES = Set.of("APPROVED", "MANUAL_REVIEW", "TRANSACTION_LIMIT", "DAILY_LIMIT");
    private final PaymentLedger ledger;
    private final RestClient limits;
    private final MeterRegistry metrics;

    Payments(PaymentLedger ledger, RestClient.Builder builder, MeterRegistry metrics,
             @Value("${railguard.limits-url:http://limits-service:8080}") String url) {
        this.ledger = ledger;
        this.metrics = metrics;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(4));
        this.limits = builder.baseUrl(url).requestFactory(factory).build();
    }

    PaymentLedger.PaymentView submit(String key, String customer, BigDecimal amount) {
        String hash = fingerprint(customer, amount);
        PaymentLedger.PaymentView payment;
        try {
            payment = ledger.register(key, hash, customer, amount);
        } catch (DuplicateKeyException conflict) {
            payment = ledger.recoverRegistration(key, hash);
        }
        return resolve(payment);
    }

    private PaymentLedger.PaymentView resolve(PaymentLedger.PaymentView payment) {
        if (!payment.state().equals("PENDING")) return payment;
        Verdict verdict;
        try {
            verdict = limits.post().uri("/internal/reservations")
                    .body(new Check(payment.customerId(), payment.amount(), payment.paymentId()))
                    .retrieve().body(Verdict.class);
        } catch (RestClientException failure) {
            metrics.counter("railguard.intake.pending", "reason", "limits_unavailable").increment();
            return payment;
        }
        if (verdict == null || verdict.outcome() == null || !OUTCOMES.contains(verdict.outcome())) return payment;
        return ledger.finishIntake(payment.paymentId(), verdict.outcome());
    }

    @Scheduled(fixedDelayString = "${railguard.retry-ms:10000}")
    void recoverPending() {
        ledger.pending().forEach(this::resolve);
    }

    static String fingerprint(String customer, BigDecimal amount) {
        try {
            byte[] value = (customer + "\n" + amount.setScale(2).toPlainString()).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private record Check(String customerId, BigDecimal amount, String paymentId) {}
    private record Verdict(String outcome) {}
}
