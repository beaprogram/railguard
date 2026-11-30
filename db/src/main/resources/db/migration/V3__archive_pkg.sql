CREATE TABLE archive_control (
    control_id NUMBER(1) PRIMARY KEY CHECK (control_id = 1)
);
INSERT INTO archive_control VALUES (1);

CREATE TABLE archive_batches (
    batch_id VARCHAR2(36 CHAR) PRIMARY KEY,
    created_at DATE NOT NULL,
    state VARCHAR2(12 CHAR) NOT NULL CHECK (state IN ('STAGED','COMPLETE')),
    row_count NUMBER DEFAULT 0 NOT NULL,
    sha256 VARCHAR2(64 CHAR)
);

CREATE TABLE archive_rows (
    batch_id VARCHAR2(36 CHAR) NOT NULL REFERENCES archive_batches(batch_id),
    payment_id VARCHAR2(36 CHAR) NOT NULL,
    created_at DATE NOT NULL,
    customer_id VARCHAR2(36 CHAR) NOT NULL,
    amount NUMBER(19,2) NOT NULL,
    state VARCHAR2(24 CHAR) NOT NULL,
    PRIMARY KEY (batch_id, payment_id, created_at)
);

CREATE OR REPLACE PACKAGE archive_pkg AUTHID DEFINER AS
    PROCEDURE archive_older_than(p_days IN NUMBER, p_batch_id IN VARCHAR2, p_max_rows IN NUMBER, p_mode IN VARCHAR2);
END archive_pkg;
/
CREATE OR REPLACE PACKAGE BODY archive_pkg AS
    PROCEDURE archive_older_than(p_days IN NUMBER, p_batch_id IN VARCHAR2, p_max_rows IN NUMBER, p_mode IN VARCHAR2) IS
        v_cutoff DATE := CAST(SYS_EXTRACT_UTC(SYSTIMESTAMP) AS DATE) - p_days;
        CURSOR eligible IS
            SELECT payment_id, created_at, customer_id, amount, state FROM (
                SELECT payment_id, created_at, customer_id, amount, state FROM payments
                WHERE created_at < v_cutoff AND state IN ('APPROVED', 'REJECTED')
                ORDER BY created_at, payment_id
            ) WHERE ROWNUM <= p_max_rows;
        TYPE id_list IS TABLE OF payments.payment_id%TYPE;
        TYPE date_list IS TABLE OF payments.created_at%TYPE;
        TYPE customer_list IS TABLE OF payments.customer_id%TYPE;
        TYPE amount_list IS TABLE OF payments.amount%TYPE;
        TYPE state_list IS TABLE OF payments.state%TYPE;
        ids id_list;
        dates date_list;
        customers_found customer_list;
        amounts amount_list;
        states state_list;
        v_count NUMBER := 0;
    BEGIN
        IF p_days IS NULL OR p_days < 30 OR p_max_rows IS NULL OR p_max_rows < 1 OR p_max_rows > 500000 THEN
            raise_application_error(-20021, 'INVALID_ARCHIVE_WINDOW');
        END IF;
        IF p_mode = 'ROW' THEN
            FOR entry IN eligible LOOP
                INSERT INTO archive_rows VALUES (
                    p_batch_id, entry.payment_id, entry.created_at, entry.customer_id, entry.amount, entry.state
                );
                v_count := v_count + 1;
            END LOOP;
        ELSIF p_mode = 'BULK' THEN
            OPEN eligible;
            LOOP
                FETCH eligible BULK COLLECT INTO ids, dates, customers_found, amounts, states LIMIT 2000;
                EXIT WHEN ids.COUNT = 0;
                FORALL i IN 1 .. ids.COUNT
                    INSERT INTO archive_rows VALUES (p_batch_id, ids(i), dates(i), customers_found(i), amounts(i), states(i));
                v_count := v_count + ids.COUNT;
            END LOOP;
            CLOSE eligible;
        ELSE
            raise_application_error(-20022, 'INVALID_ARCHIVE_MODE');
        END IF;
        UPDATE archive_batches SET row_count = v_count WHERE batch_id = p_batch_id;
    END;
END archive_pkg;
/
