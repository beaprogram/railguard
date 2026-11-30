package dev.railguard.limitsservice;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.SqlParameter;
import org.springframework.jdbc.core.simple.SimpleJdbcCall;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class LimitsApi {
    private final ReservationStore reservations;

    LimitsApi(ReservationStore reservations) {
        this.reservations = reservations;
    }

    @PostMapping("/internal/reservations")
    Verdict reserve(@RequestBody Request request) {
        if (request.customerId() == null || request.customerId().length() > 36
                || request.paymentId() == null || !request.paymentId().matches("[0-9a-f-]{36}")
                || request.amount() == null || request.amount().scale() > 2) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid reservation request");
        }
        try {
            return reservations.reserve(request);
        } catch (DataAccessException failure) {
            return switch (oracleCode(failure)) {
                case 20001 -> new Verdict("TRANSACTION_LIMIT");
                case 20002 -> new Verdict("DAILY_LIMIT");
                case 20003 -> throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Customer not found");
                case 20004 -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid amount");
                case 20005 -> throw new ResponseStatusException(HttpStatus.CONFLICT, "Reservation conflict");
                default -> throw failure;
            };
        }
    }

    private static int oracleCode(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) return sql.getErrorCode();
        }
        return 0;
    }

    record Request(String customerId, BigDecimal amount, String paymentId) {}
    record Verdict(String outcome) {}
}

@Service
class ReservationStore {
    private final JdbcTemplate jdbc;
    private final SimpleJdbcCall call;

    ReservationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        call = new SimpleJdbcCall(jdbc).withCatalogName("LIMITS_PKG").withProcedureName("CHECK_AND_RESERVE")
                .withoutProcedureColumnMetaDataAccess()
                .declareParameters(new SqlParameter("P_CUSTOMER_ID", Types.VARCHAR),
                        new SqlParameter("P_AMOUNT", Types.NUMERIC), new SqlParameter("P_PAYMENT_ID", Types.VARCHAR));
    }

    @Transactional
    public LimitsApi.Verdict reserve(LimitsApi.Request request) {
        call.execute(Map.of("P_CUSTOMER_ID", request.customerId(), "P_AMOUNT", request.amount(),
                "P_PAYMENT_ID", request.paymentId()));
        Integer review = jdbc.queryForObject(
                "SELECT requires_review FROM limit_reservations WHERE payment_id = ?", Integer.class, request.paymentId());
        return new LimitsApi.Verdict(Integer.valueOf(1).equals(review) ? "MANUAL_REVIEW" : "APPROVED");
    }
}
