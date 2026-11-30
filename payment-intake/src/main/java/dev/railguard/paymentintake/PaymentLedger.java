package dev.railguard.paymentintake;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class PaymentLedger {
    private static final String HISTORY = "SELECT action,actor,detail,created_at FROM audit_log WHERE payment_id=? ORDER BY audit_id";
    private final JdbcTemplate jdbc;
    private final EntityManager entities;

    PaymentLedger(JdbcTemplate jdbc, EntityManager entities) {
        this.jdbc = jdbc;
        this.entities = entities;
    }

    @Transactional
    public PaymentView register(String key, String hash, String customer, BigDecimal amount) {
        PaymentRequest existing = findKey(key);
        if (existing != null) return acceptSame(existing, hash);
        Integer customers = jdbc.queryForObject("SELECT COUNT(*) FROM customers WHERE customer_id=?", Integer.class, customer);
        if (customers == null || customers == 0) throw error(HttpStatus.NOT_FOUND, "Customer not found");
        String id = UUID.randomUUID().toString();
        LocalDateTime now = now();
        jdbc.update("""
                INSERT INTO payment_requests(payment_id,idempotency_key,payload_hash,customer_id,amount,created_at,updated_at,state)
                VALUES (?,?,?,?,?,?,?,'PENDING')
                """, id, key, hash, customer, amount, now, now);
        jdbc.update("INSERT INTO payments(payment_id,created_at,customer_id,amount,state) VALUES (?,?,?,?,'PENDING')",
                id, now, customer, amount);
        audit(id, "RECEIVED", "intake", null);
        return view(entities.find(PaymentRequest.class, id));
    }

    @Transactional(readOnly = true)
    public PaymentView recoverRegistration(String key, String hash) {
        PaymentRequest payment = findKey(key);
        if (payment == null) throw error(HttpStatus.CONFLICT, "Concurrent request could not be recovered");
        return acceptSame(payment, hash);
    }

    private PaymentRequest findKey(String key) {
        return entities.createQuery("SELECT p FROM PaymentRequest p WHERE p.idempotencyKey=:key", PaymentRequest.class)
                .setParameter("key", key).getResultStream().findFirst().orElse(null);
    }

    private PaymentView acceptSame(PaymentRequest payment, String hash) {
        if (!payment.payloadHash.equals(hash)) throw error(HttpStatus.CONFLICT, "Idempotency key already has a different payload");
        return view(payment);
    }

    @Transactional
    public PaymentView finishIntake(String paymentId, String outcome) {
        PaymentRequest payment = find(paymentId, LockModeType.PESSIMISTIC_WRITE);
        if (!payment.state.equals("PENDING")) return view(payment);
        if (outcome.equals("APPROVED")) {
            transition(payment, "APPROVED");
            audit(paymentId, "AUTO_APPROVED", "limits-service", null);
        } else {
            transition(payment, "REVIEW");
            jdbc.update("INSERT INTO exceptions(payment_id,created_at,reason,state) VALUES (?,?,?,'OPEN')",
                    paymentId, payment.createdAt, outcome);
            audit(paymentId, "QUEUED_FOR_REVIEW", "limits-service", outcome);
        }
        entities.flush();
        return view(payment);
    }

    @Transactional
    public PaymentView review(String id, long version, String actor, boolean approve, String note) {
        PaymentRequest payment = find(id, LockModeType.PESSIMISTIC_WRITE);
        if (!payment.state.equals("REVIEW") || payment.version != version) {
            throw error(HttpStatus.CONFLICT, "The exception is no longer at this version");
        }
        try {
            if (approve) {
                jdbc.update("BEGIN limits_pkg.check_and_reserve(?,?,?); END;", payment.customerId, payment.amount, id);
            } else {
                jdbc.update("BEGIN limits_pkg.release_reservation(?,?); END;", payment.customerId, id);
            }
        } catch (DataAccessException failure) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof SQLException sql && (sql.getErrorCode() == 20001 || sql.getErrorCode() == 20002)) {
                    throw error(HttpStatus.CONFLICT, "The payment still exceeds a hard limit");
                }
            }
            throw failure;
        }
        String state = approve ? "APPROVED" : "REJECTED";
        int updated = jdbc.update("""
                UPDATE exceptions SET state=?, reviewed_by=?, review_note=?, reviewed_at=?
                WHERE payment_id=? AND created_at=? AND state='OPEN'
                """, state, actor, note, now(), id, payment.createdAt);
        if (updated != 1) throw error(HttpStatus.CONFLICT, "The exception is no longer open");
        transition(payment, state);
        audit(id, "REVIEW_" + state, actor, note);
        entities.flush();
        return view(payment);
    }

    @Transactional(readOnly = true)
    public PaymentView get(String id) {
        return view(find(id, LockModeType.NONE));
    }

    public List<CustomerView> customers() {
        return jdbc.query("""
                SELECT c.customer_id,c.display_name,l.daily_limit,l.transaction_limit,l.review_threshold,
                       COALESCE(u.used_amount,0) AS used
                FROM customers c JOIN limits l ON l.customer_id=c.customer_id
                LEFT JOIN daily_usage u ON u.customer_id=c.customer_id
                    AND u.business_day=TRUNC(CAST(SYS_EXTRACT_UTC(SYSTIMESTAMP) AS DATE))
                ORDER BY c.customer_id
                """, (row, n) -> new CustomerView(row.getString(1), row.getString(2), row.getBigDecimal(3),
                        row.getBigDecimal(4), row.getBigDecimal(5), row.getBigDecimal(6)));
    }

    public List<QueueItem> queue(String state) {
        return jdbc.query("""
                SELECT e.payment_id,e.created_at,e.reason,e.state,p.customer_id,p.amount,p.version
                FROM exceptions e JOIN payment_requests p ON p.payment_id=e.payment_id
                WHERE e.state=? AND e.created_at >= TRUNC(CAST(SYS_EXTRACT_UTC(SYSTIMESTAMP) AS DATE))-30
                ORDER BY e.created_at DESC,e.payment_id
                FETCH FIRST 100 ROWS ONLY
                """, (row, n) -> new QueueItem(row.getString(1), row.getTimestamp(2).toLocalDateTime(),
                        row.getString(3), row.getString(4), row.getString(5), row.getBigDecimal(6), row.getLong(7)), state);
    }

    public List<AuditEntry> history(String id) {
        get(id);
        return jdbc.query(HISTORY, (r, n) -> new AuditEntry(r.getString(1), r.getString(2), r.getString(3),
                r.getTimestamp(4).toLocalDateTime()), id);
    }

    public List<PaymentView> pending() {
        return jdbc.query("""
                SELECT payment_id,customer_id,amount,state,version,created_at FROM payment_requests
                WHERE state='PENDING' ORDER BY created_at FETCH FIRST 20 ROWS ONLY
                """, (r,n) -> new PaymentView(r.getString(1),r.getString(2),r.getBigDecimal(3),r.getString(4),
                        r.getLong(5),r.getTimestamp(6).toLocalDateTime()));
    }

    private void transition(PaymentRequest payment, String state) {
        payment.state = state;
        payment.updatedAt = now();
        int updated = jdbc.update("UPDATE payments SET state=? WHERE payment_id=? AND created_at=?",
                state, payment.paymentId, payment.createdAt);
        if (updated != 1) throw error(HttpStatus.CONFLICT, "Payment history is missing");
    }

    private PaymentRequest find(String id, LockModeType lock) {
        PaymentRequest payment = entities.find(PaymentRequest.class, id, lock);
        if (payment == null) throw error(HttpStatus.NOT_FOUND, "Payment not found");
        return payment;
    }

    private void audit(String id, String action, String actor, String detail) {
        jdbc.update("INSERT INTO audit_log(payment_id,action,actor,detail,created_at) VALUES (?,?,?,?,?)",
                id, action, actor, detail, now());
    }

    static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS);
    }

    private static PaymentView view(PaymentRequest p) {
        return new PaymentView(p.paymentId, p.customerId, p.amount, p.state, p.version, p.createdAt);
    }

    private static ResponseStatusException error(HttpStatus status, String detail) {
        return new ResponseStatusException(status, detail);
    }

    record PaymentView(String paymentId, String customerId, BigDecimal amount, String state,
                       long version, LocalDateTime createdAt) {}
    record CustomerView(String id, String name, BigDecimal dailyLimit, BigDecimal perPaymentLimit,
                        BigDecimal reviewThreshold, BigDecimal usedToday) {}
    record QueueItem(String paymentId, LocalDateTime createdAt, String reason, String state,
                     String customerId, BigDecimal amount, long version) {}
    record AuditEntry(String action, String actor, String detail, LocalDateTime createdAt) {}
}
