package dev.railguard.limitsservice;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.oracle.OracleContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
class LimitsOracleIT {
    @Container
    static final OracleContainer DATABASE = new OracleContainer(DockerImageName.parse(
            "gvenzl/oracle-free@sha256:48a3d9db7fa7c2a2fdbdf5fff7502c93e807349a2d625718fe61668cc3daa844"));

    @BeforeAll
    static void migrate() {
        Flyway.configure().dataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword())
                .load().migrate();
    }

    @Test
    void competingTransactionsCannotExceedDailyLimit() throws Exception {
        int attempts = 64;
        var ready = new CountDownLatch(8);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(8)) {
            List<java.util.concurrent.Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < attempts; i++) {
                results.add(pool.submit(() -> {
                    ready.countDown();
                    if (!start.await(30, TimeUnit.SECONDS)) throw new IllegalStateException("Workers did not start");
                    return reserve("DEMO-001", 100, UUID.randomUUID().toString(), true);
                }));
            }
            assertThat(ready.await(30, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<Integer> codes = new ArrayList<>();
            for (var result : results) codes.add(result.get(60, TimeUnit.SECONDS));
            long accepted = codes.stream().filter(code -> code == 0).count();
            long limited = codes.stream().filter(code -> code == 20002).count();
            int usage = value("SELECT used_amount FROM daily_usage WHERE customer_id='DEMO-001'");
            assertThat(accepted).isEqualTo(10);
            assertThat(limited).isEqualTo(54);
            assertThat(usage).isEqualTo(1000);
            System.out.printf("LIMIT_BENCH attempted=%d accepted=%d daily_limited=%d peak_concurrency=8 used=%d cap=1000 violations=%d%n",
                    attempts, accepted, limited, usage, usage > 1000 ? 1 : 0);
        }
    }

    @Test
    void replayAndRollbackKeepReservationAccountingConsistent() throws SQLException {
        String id = UUID.randomUUID().toString();
        assertThat(reserve("DEMO-002", 1500, id, false)).isZero();
        assertThat(value("SELECT COUNT(*) FROM limit_reservations WHERE customer_id='DEMO-002'")).isZero();
        assertThat(reserve("DEMO-002", 1500, id, true)).isZero();
        assertThat(reserve("DEMO-002", 1500, id, true)).isZero();
        assertThat(reserve("DEMO-002", 1499, id, true)).isEqualTo(20005);
        assertThat(reserve("DEMO-002", 1501, UUID.randomUUID().toString(), true)).isEqualTo(20001);
        assertThat(value("SELECT used_amount FROM daily_usage WHERE customer_id='DEMO-002'")).isEqualTo(1500);
        try (Connection connection = connect()) {
            for (int attempt = 0; attempt < 2; attempt++) {
                try (var call = connection.prepareCall("{call LIMITS_PKG.RELEASE_RESERVATION(?,?)}")) {
                    call.setString(1, "DEMO-002");
                    call.setString(2, id);
                    call.execute();
                }
            }
            connection.commit();
        }
        assertThat(value("SELECT used_amount FROM daily_usage WHERE customer_id='DEMO-002'")).isZero();
    }

    private static int reserve(String customer, int amount, String id, boolean commit) throws SQLException {
        try (Connection connection = connect();
             var call = connection.prepareCall("{call LIMITS_PKG.CHECK_AND_RESERVE(?,?,?)}")) {
            call.setString(1, customer);
            call.setInt(2, amount);
            call.setString(3, id);
            try {
                call.execute();
                if (commit) connection.commit();
                else connection.rollback();
                return 0;
            } catch (SQLException failure) {
                connection.rollback();
                return failure.getErrorCode();
            }
        }
    }

    private static int value(String sql) throws SQLException {
        try (var connection = connect(); var statement = connection.createStatement(); var rows = statement.executeQuery(sql)) {
            assertThat(rows.next()).isTrue();
            return rows.getInt(1);
        }
    }

    private static Connection connect() throws SQLException {
        Connection c = DriverManager.getConnection(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        c.setAutoCommit(false);
        return c;
    }
}
