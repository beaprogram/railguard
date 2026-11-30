CREATE OR REPLACE PACKAGE limits_pkg AUTHID DEFINER AS
    PROCEDURE check_and_reserve(
        p_customer_id IN VARCHAR2,
        p_amount IN NUMBER,
        p_payment_id IN VARCHAR2
    );
    PROCEDURE release_reservation(p_customer_id IN VARCHAR2, p_payment_id IN VARCHAR2);
END limits_pkg;
/
CREATE OR REPLACE PACKAGE BODY limits_pkg AS
    PROCEDURE lock_customer(
        p_customer_id IN VARCHAR2,
        p_daily OUT NUMBER,
        p_transaction OUT NUMBER,
        p_review OUT NUMBER
    ) IS
    BEGIN
        SELECT daily_limit, transaction_limit, review_threshold
          INTO p_daily, p_transaction, p_review
          FROM limits WHERE customer_id = p_customer_id FOR UPDATE;
    EXCEPTION WHEN NO_DATA_FOUND THEN
        raise_application_error(-20003, 'CUSTOMER_NOT_FOUND');
    END;

    PROCEDURE check_and_reserve(
        p_customer_id IN VARCHAR2,
        p_amount IN NUMBER,
        p_payment_id IN VARCHAR2
    ) IS
        v_day DATE;
        v_daily NUMBER;
        v_tx NUMBER;
        v_review NUMBER;
        v_used NUMBER;
        v_previous limit_reservations%ROWTYPE;
    BEGIN
        IF p_amount IS NULL OR p_amount <= 0 OR p_amount > 999999999999.99
           OR p_amount <> ROUND(p_amount, 2) OR p_payment_id IS NULL THEN
            raise_application_error(-20004, 'INVALID_RESERVATION_INPUT');
        END IF;
        lock_customer(p_customer_id, v_daily, v_tx, v_review);
        BEGIN
            SELECT * INTO v_previous FROM limit_reservations WHERE payment_id = p_payment_id;
            IF v_previous.customer_id <> p_customer_id OR v_previous.amount <> p_amount
               OR v_previous.released = 1 THEN
                raise_application_error(-20005, 'RESERVATION_CONFLICT');
            END IF;
            RETURN;
        EXCEPTION WHEN NO_DATA_FOUND THEN NULL;
        END;
        v_day := TRUNC(CAST(SYS_EXTRACT_UTC(SYSTIMESTAMP) AS DATE));
        IF p_amount > v_tx THEN
            raise_application_error(-20001, 'TRANSACTION_LIMIT');
        END IF;
        BEGIN
            SELECT used_amount INTO v_used FROM daily_usage
              WHERE customer_id = p_customer_id AND business_day = v_day;
        EXCEPTION WHEN NO_DATA_FOUND THEN
            v_used := 0;
        END;
        IF v_used + p_amount > v_daily THEN
            raise_application_error(-20002, 'DAILY_LIMIT');
        END IF;

        INSERT INTO limit_reservations (
            payment_id, customer_id, business_day, amount, requires_review
        ) VALUES (
            p_payment_id, p_customer_id, v_day, p_amount, CASE WHEN p_amount >= v_review THEN 1 ELSE 0 END
        );
        MERGE INTO daily_usage u
        USING (SELECT p_customer_id AS customer_id, v_day AS business_day FROM dual) s
        ON (u.customer_id = s.customer_id AND u.business_day = s.business_day)
        WHEN MATCHED THEN UPDATE SET u.used_amount = u.used_amount + p_amount
        WHEN NOT MATCHED THEN INSERT (customer_id, business_day, used_amount)
            VALUES (p_customer_id, v_day, p_amount);
    EXCEPTION WHEN DUP_VAL_ON_INDEX THEN
        raise_application_error(-20005, 'RESERVATION_CONFLICT');
    END;

    PROCEDURE release_reservation(p_customer_id IN VARCHAR2, p_payment_id IN VARCHAR2) IS
        v_daily NUMBER;
        v_tx NUMBER;
        v_review NUMBER;
        v_reservation limit_reservations%ROWTYPE;
    BEGIN
        lock_customer(p_customer_id, v_daily, v_tx, v_review);
        BEGIN
            SELECT * INTO v_reservation FROM limit_reservations WHERE payment_id = p_payment_id;
        EXCEPTION WHEN NO_DATA_FOUND THEN RETURN;
        END;
        IF v_reservation.customer_id <> p_customer_id THEN
            raise_application_error(-20005, 'RESERVATION_CONFLICT');
        END IF;
        IF v_reservation.released = 0 THEN
            UPDATE daily_usage SET used_amount = used_amount - v_reservation.amount
              WHERE customer_id = p_customer_id AND business_day = v_reservation.business_day;
            UPDATE limit_reservations SET released = 1 WHERE payment_id = p_payment_id;
        END IF;
    END;
END limits_pkg;
/
