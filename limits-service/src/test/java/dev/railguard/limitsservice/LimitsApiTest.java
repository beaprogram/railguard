package dev.railguard.limitsservice;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.web.server.ResponseStatusException;

class LimitsApiTest {
    private final ReservationStore store = mock(ReservationStore.class);
    private final LimitsApi api = new LimitsApi(store);

    @Test
    void hardLimitIsAnExplicitBusinessOutcome() {
        var request = new LimitsApi.Request("DEMO-001", new BigDecimal("250.00"), UUID.randomUUID().toString());
        when(store.reserve(request)).thenThrow(new UncategorizedSQLException("reserve", "call",
                new SQLException("DAILY_LIMIT", "72000", 20002)));
        assertThat(api.reserve(request).outcome()).isEqualTo("DAILY_LIMIT");
    }

    @Test
    void badRequestNeverTouchesOracle() {
        assertThatThrownBy(() -> api.reserve(new LimitsApi.Request("DEMO-001", BigDecimal.ONE, "bad")))
                .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(store);
    }
}
