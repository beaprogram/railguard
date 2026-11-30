package dev.railguard.archiveservice;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ArchiveStore {
    private final JdbcTemplate jdbc;
    ArchiveStore(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Transactional
    public Batch stage() {
        jdbc.queryForObject("SELECT control_id FROM archive_control WHERE control_id=1 FOR UPDATE", Integer.class);
        Batch existing = jdbc.query("""
                SELECT batch_id,row_count FROM archive_batches WHERE state='STAGED'
                ORDER BY created_at FETCH FIRST 1 ROW ONLY
                """, (row, n) -> new Batch(row.getString(1), row.getInt(2))).stream().findFirst().orElse(null);
        if (existing != null) return existing;
        String id = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO archive_batches(batch_id,created_at,state) VALUES (?,SYS_EXTRACT_UTC(SYSTIMESTAMP),'STAGED')", id);
        jdbc.update("BEGIN archive_pkg.archive_older_than(30,?,2000,'BULK'); END;", id);
        int rows = jdbc.queryForObject("SELECT row_count FROM archive_batches WHERE batch_id=?", Integer.class, id);
        if (rows == 0) {
            jdbc.update("DELETE FROM archive_batches WHERE batch_id=?", id);
            return null;
        }
        return new Batch(id, rows);
    }

    public boolean hasStagedBatch() {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT CASE WHEN EXISTS (SELECT 1 FROM archive_batches WHERE state='STAGED') THEN 1 ELSE 0 END FROM dual",
                Boolean.class));
    }

    public String content(String id) {
        StringBuilder file = new StringBuilder("payment_id,created_at_utc,customer_id,amount,state\n");
        jdbc.query("""
                SELECT payment_id,TO_CHAR(created_at,'YYYY-MM-DD"T"HH24:MI:SS"Z"'),customer_id,amount,state
                FROM archive_rows WHERE batch_id=? ORDER BY created_at,payment_id
                """, row -> {
            file.append(row.getString(1)).append(',').append(row.getString(2)).append(',')
                .append(csvField(row.getString(3))).append(',').append(row.getBigDecimal(4).setScale(2).toPlainString())
                .append(',').append(row.getString(5)).append('\n');
        }, id);
        return file.toString();
    }

    static String csvField(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    @Transactional
    public void complete(Batch batch, String digest) {
        String state = jdbc.queryForObject("SELECT state FROM archive_batches WHERE batch_id=? FOR UPDATE", String.class, batch.id());
        if ("COMPLETE".equals(state)) return;
        int deleted = jdbc.update("""
                DELETE FROM payments p WHERE p.state IN ('APPROVED','REJECTED') AND EXISTS (
                    SELECT 1 FROM archive_rows a WHERE a.batch_id=? AND p.payment_id=a.payment_id AND p.created_at=a.created_at
                )
                """, batch.id());
        if (deleted != batch.rows()) throw new IllegalStateException("Archive source row count changed");
        jdbc.update("DELETE FROM archive_rows WHERE batch_id=?", batch.id());
        jdbc.update("UPDATE archive_batches SET state='COMPLETE',sha256=? WHERE batch_id=?", digest, batch.id());
    }

    record Batch(String id, int rows) {}
}
