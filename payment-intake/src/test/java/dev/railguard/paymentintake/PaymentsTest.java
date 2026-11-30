package dev.railguard.paymentintake;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class PaymentsTest {
    @Test
    void fingerprintsIdentifySemanticAmountsAndCustomers() {
        var original = Payments.fingerprint("DEMO-001", new BigDecimal("1"));
        assertThat(Payments.fingerprint("DEMO-001", new BigDecimal("1.00"))).isEqualTo(original);
        assertThat(Payments.fingerprint("DEMO-001", new BigDecimal("1.01"))).isNotEqualTo(original);
        assertThat(Payments.fingerprint("DEMO-002", new BigDecimal("1.00"))).isNotEqualTo(original);
    }
}
