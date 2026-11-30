SET SERVEROUTPUT ON SIZE UNLIMITED
SET PAGESIZE 100
SET LINESIZE 170
SET FEEDBACK OFF

INSERT INTO payments(payment_id,created_at,customer_id,amount,state)
SELECT 'ARCH-' || TO_CHAR(LEVEL), DATE '2025-01-01' + MOD(LEVEL,80) + MOD(LEVEL,86400)/86400,
       'BENCH', 25, 'APPROVED' FROM dual CONNECT BY LEVEL <= 500000;
COMMIT;

DECLARE
    v_start NUMBER;
    v_rows NUMBER;
    v_total NUMBER;
    v_elapsed NUMBER;
    v_mode VARCHAR2(4);
BEGIN
    FOR trial IN 1..3 LOOP
        FOR pass IN 1..2 LOOP
            v_mode := CASE WHEN MOD(trial+pass,2)=0 THEN 'ROW' ELSE 'BULK' END;
            INSERT INTO archive_batches(batch_id,created_at,state) VALUES ('BENCH',SYSDATE,'STAGED');
            v_start := DBMS_UTILITY.GET_TIME;
            archive_pkg.archive_older_than(30,'BENCH',500000,v_mode);
            v_elapsed := (DBMS_UTILITY.GET_TIME-v_start)/100;
            SELECT COUNT(*), SUM(amount) INTO v_rows,v_total FROM archive_rows WHERE batch_id='BENCH';
            IF v_rows<>500000 OR v_total<>12500000 THEN
                raise_application_error(-20201,'Archive output differs from fixture');
            END IF;
            DBMS_OUTPUT.PUT_LINE('ARCHIVE|'||v_mode||'|'||trial||'|'||v_rows||'|'||v_elapsed||'|'||ROUND(v_rows/v_elapsed,2));
            ROLLBACK;
        END LOOP;
    END LOOP;
END;
/

INSERT INTO payment_requests (payment_id,idempotency_key,payload_hash,customer_id,amount,created_at,updated_at,state)
SELECT 'QUEUE-'||LEVEL,'QUEUE-'||LEVEL,'BENCH','DEMO-001',25,
       DATE '2026-11-01' - MOD(LEVEL,365) + MOD(LEVEL,86400)/86400,
       DATE '2026-11-01' - MOD(LEVEL,365), 'REVIEW'
FROM dual CONNECT BY LEVEL <= 500000;
INSERT INTO exceptions (payment_id,created_at,reason,state)
SELECT payment_id,created_at,'MANUAL_REVIEW',
       CASE WHEN MOD(TO_NUMBER(SUBSTR(payment_id,7)),11)=0 THEN 'OPEN' ELSE 'APPROVED' END
FROM payment_requests;
COMMIT;
BEGIN
    DBMS_STATS.GATHER_TABLE_STATS(USER,'EXCEPTIONS',CASCADE=>TRUE);
    DBMS_STATS.GATHER_TABLE_STATS(USER,'PAYMENT_REQUESTS',CASCADE=>TRUE);
END;
/

EXPLAIN PLAN SET STATEMENT_ID='BASELINE' FOR
SELECT e.payment_id,e.created_at,e.reason,e.state,p.customer_id,p.amount,p.version
FROM exceptions e JOIN payment_requests p ON p.payment_id=e.payment_id
WHERE e.state='OPEN' AND TRUNC(e.created_at) >= DATE '2026-10-03'
ORDER BY e.created_at DESC,e.payment_id FETCH FIRST 100 ROWS ONLY;
SELECT * FROM TABLE(DBMS_XPLAN.DISPLAY(NULL,'BASELINE','BASIC +PARTITION +PREDICATE'));

DECLARE
    baseline CONSTANT VARCHAR2(1000) :=
      q'[SELECT e.payment_id,e.created_at,e.reason,e.state,p.customer_id,p.amount,p.version
         FROM exceptions e JOIN payment_requests p ON p.payment_id=e.payment_id
         WHERE e.state='OPEN' AND TRUNC(e.created_at)>=DATE '2026-10-03'
         ORDER BY e.created_at DESC,e.payment_id FETCH FIRST 100 ROWS ONLY]';
    pruned CONSTANT VARCHAR2(1000) := REPLACE(baseline,'TRUNC(e.created_at)','e.created_at');
    baseline_ids VARCHAR2(4000);
    indexed_ids VARCHAR2(4000);
    pruned_ids VARCHAR2(4000);
    PROCEDURE measure(p_name VARCHAR2,p_sql VARCHAR2,p_ids OUT VARCHAR2) IS
        TYPE t_ref IS REF CURSOR;
        c t_ref;
        v_id VARCHAR2(36);
        v_date DATE;
        v_reason VARCHAR2(32);
        v_state VARCHAR2(16);
        v_customer VARCHAR2(36);
        v_amount NUMBER;
        v_version NUMBER;
        v_start NUMBER;
        v_elapsed NUMBER;
        v_count NUMBER;
        v_signature VARCHAR2(4000);
    BEGIN
        FOR iteration IN 0..50 LOOP
            IF iteration=1 THEN v_start := DBMS_UTILITY.GET_TIME; END IF;
            v_count:=0;
            v_signature:='';
            OPEN c FOR p_sql;
            LOOP
                FETCH c INTO v_id,v_date,v_reason,v_state,v_customer,v_amount,v_version;
                EXIT WHEN c%NOTFOUND;
                v_count:=v_count+1;
                v_signature:=v_signature||v_id||',';
            END LOOP;
            CLOSE c;
        END LOOP;
        v_elapsed := (DBMS_UTILITY.GET_TIME-v_start)*10;
        IF v_count<>100 THEN raise_application_error(-20202,'Expected page size of 100'); END IF;
        p_ids:=v_signature;
        DBMS_OUTPUT.PUT_LINE('QUEUE|'||p_name||'|50|'||v_count||'|'||v_elapsed||'|'||v_elapsed/50);
    END;
BEGIN
    measure('BASELINE',baseline,baseline_ids);
    EXECUTE IMMEDIATE 'CREATE INDEX exception_queue_idx ON exceptions(state,created_at DESC,payment_id) LOCAL';
    DBMS_STATS.GATHER_TABLE_STATS(USER,'EXCEPTIONS',CASCADE=>TRUE);
    measure('INDEX_ONLY',baseline,indexed_ids);
    measure('INDEX_AND_PRUNING',pruned,pruned_ids);
    IF baseline_ids<>indexed_ids OR baseline_ids<>pruned_ids THEN
        raise_application_error(-20203,'Queue variants returned different payment IDs');
    END IF;
END;
/

EXPLAIN PLAN SET STATEMENT_ID='INDEX_ONLY' FOR
SELECT e.payment_id,e.created_at,e.reason,e.state,p.customer_id,p.amount,p.version
FROM exceptions e JOIN payment_requests p ON p.payment_id=e.payment_id
WHERE e.state='OPEN' AND TRUNC(e.created_at)>=DATE '2026-10-03'
ORDER BY e.created_at DESC,e.payment_id FETCH FIRST 100 ROWS ONLY;
SELECT * FROM TABLE(DBMS_XPLAN.DISPLAY(NULL,'INDEX_ONLY','BASIC +PARTITION +PREDICATE'));
EXPLAIN PLAN SET STATEMENT_ID='INDEX_AND_PRUNING' FOR
SELECT e.payment_id,e.created_at,e.reason,e.state,p.customer_id,p.amount,p.version
FROM exceptions e JOIN payment_requests p ON p.payment_id=e.payment_id
WHERE e.state='OPEN' AND e.created_at>=DATE '2026-10-03'
ORDER BY e.created_at DESC,e.payment_id FETCH FIRST 100 ROWS ONLY;
SELECT * FROM TABLE(DBMS_XPLAN.DISPLAY(NULL,'INDEX_AND_PRUNING','BASIC +PARTITION +PREDICATE'));

CREATE TABLE payment_exchange FOR EXCHANGE WITH TABLE payments;
CREATE UNIQUE INDEX payment_exchange_pk ON payment_exchange(payment_id,created_at);
DECLARE
    v_start NUMBER;
    v_before NUMBER;
    v_after NUMBER;
    v_exchanged NUMBER;
    v_elapsed NUMBER;
BEGIN
    SELECT COUNT(*) INTO v_before FROM payments
      WHERE created_at >= DATE '2025-02-01' AND created_at < DATE '2025-03-01';
    v_start:=DBMS_UTILITY.GET_TIME;
    EXECUTE IMMEDIATE q'[ALTER TABLE payments EXCHANGE PARTITION FOR (DATE '2025-02-01')
        WITH TABLE payment_exchange INCLUDING INDEXES WITHOUT VALIDATION]';
    v_elapsed:=(DBMS_UTILITY.GET_TIME-v_start)*10;
    SELECT COUNT(*) INTO v_after FROM payments
      WHERE created_at >= DATE '2025-02-01' AND created_at < DATE '2025-03-01';
    SELECT COUNT(*) INTO v_exchanged FROM payment_exchange;
    IF v_after<>0 OR v_before<>v_exchanged THEN
        raise_application_error(-20204,'Partition exchange row counts differ');
    END IF;
    DBMS_OUTPUT.PUT_LINE('EXCHANGE|'||v_before||'|'||v_exchanged||'|'||v_after||'|'||v_elapsed);
END;
/
