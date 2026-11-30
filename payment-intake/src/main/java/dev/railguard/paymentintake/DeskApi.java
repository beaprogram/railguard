package dev.railguard.paymentintake;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
class DeskApi {
    private final Payments payments;
    private final PaymentLedger ledger;

    DeskApi(Payments payments, PaymentLedger ledger) {
        this.payments = payments;
        this.ledger = ledger;
    }

    @GetMapping("/csrf")
    Map<String, String> csrf(CsrfToken token) {
        return Map.of("header", token.getHeaderName(), "token", token.getToken());
    }

    @GetMapping("/me")
    Map<String, Object> me(Authentication authentication) {
        return Map.of("username", authentication.getName(), "roles", authentication.getAuthorities()
                .stream().map(a -> a.getAuthority().replace("ROLE_", "")).toList());
    }

    @GetMapping("/customers")
    List<PaymentLedger.CustomerView> customers() {
        return ledger.customers();
    }

    @PostMapping("/payments")
    @PreAuthorize("hasAnyRole('ANALYST','REVIEWER','ADMIN')")
    ResponseEntity<PaymentLedger.PaymentView> submit(@RequestHeader("Idempotency-Key") String key,
                                                     @Valid @RequestBody Intake body) {
        if (!key.matches("[A-Za-z0-9._:-]{8,100}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid Idempotency-Key");
        }
        var payment = payments.submit(key, body.customerId(), body.amount());
        return ResponseEntity.status(payment.state().equals("PENDING") ? HttpStatus.ACCEPTED : HttpStatus.OK).body(payment);
    }

    @GetMapping("/payments/{id}")
    PaymentLedger.PaymentView get(@PathVariable String id) { return ledger.get(id); }

    @GetMapping("/payments/{id}/audit")
    List<PaymentLedger.AuditEntry> audit(@PathVariable String id) { return ledger.history(id); }

    @GetMapping("/exceptions")
    List<PaymentLedger.QueueItem> queue(@RequestParam(defaultValue = "OPEN") String state) {
        if (!Set.of("OPEN","APPROVED","REJECTED").contains(state)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid queue state");
        }
        return ledger.queue(state);
    }

    @PostMapping("/exceptions/{id}/decision")
    @PreAuthorize("hasAnyRole('REVIEWER','ADMIN')")
    PaymentLedger.PaymentView review(@PathVariable String id, @Valid @RequestBody Review request, Principal user) {
        return ledger.review(id, request.version(), user.getName(), request.decision().equals("APPROVE"), request.note().trim());
    }

    record Intake(@NotBlank @Size(max = 36) String customerId,
                  @NotNull @DecimalMin("0.01") @Digits(integer = 12, fraction = 2) BigDecimal amount) {}
    record Review(@NotNull @Min(0) Long version, @NotNull @Pattern(regexp = "APPROVE|REJECT") String decision,
                  @NotBlank @Size(max = 500) String note) {}
}
