CREATE TABLE customers (
    customer_id VARCHAR2(36 CHAR) PRIMARY KEY,
    display_name VARCHAR2(120 CHAR) NOT NULL
);

CREATE TABLE limits (
    customer_id VARCHAR2(36 CHAR) PRIMARY KEY REFERENCES customers(customer_id),
    daily_limit NUMBER(19,2) NOT NULL,
    transaction_limit NUMBER(19,2) NOT NULL,
    review_threshold NUMBER(19,2) NOT NULL,
    CONSTRAINT limits_positive CHECK (daily_limit > 0 AND transaction_limit > 0
        AND review_threshold > 0 AND review_threshold <= transaction_limit)
);

CREATE TABLE daily_usage (
    customer_id VARCHAR2(36 CHAR) NOT NULL REFERENCES limits(customer_id),
    business_day DATE NOT NULL,
    used_amount NUMBER(19,2) NOT NULL CHECK (used_amount >= 0),
    PRIMARY KEY (customer_id, business_day)
);

CREATE TABLE limit_reservations (
    payment_id VARCHAR2(36 CHAR) PRIMARY KEY,
    customer_id VARCHAR2(36 CHAR) NOT NULL REFERENCES limits(customer_id),
    business_day DATE NOT NULL,
    amount NUMBER(19,2) NOT NULL CHECK (amount > 0),
    requires_review NUMBER(1) NOT NULL CHECK (requires_review IN (0,1)),
    released NUMBER(1) DEFAULT 0 NOT NULL CHECK (released IN (0,1))
);

-- The durable registry keeps idempotency even after a payment's history is archived.
CREATE TABLE payment_requests (
    payment_id VARCHAR2(36 CHAR) PRIMARY KEY,
    idempotency_key VARCHAR2(100 CHAR) NOT NULL UNIQUE,
    payload_hash VARCHAR2(64 CHAR) NOT NULL,
    customer_id VARCHAR2(36 CHAR) NOT NULL REFERENCES customers(customer_id),
    amount NUMBER(19,2) NOT NULL CHECK (amount > 0),
    created_at DATE NOT NULL,
    updated_at DATE NOT NULL,
    state VARCHAR2(24 CHAR) NOT NULL,
    version NUMBER(19) DEFAULT 0 NOT NULL,
    CONSTRAINT request_state CHECK (state IN ('PENDING','APPROVED','REVIEW','REJECTED'))
);

-- Local primary-key index permits exchanging complete date partitions later.
CREATE TABLE payments (
    payment_id VARCHAR2(36 CHAR) NOT NULL,
    created_at DATE NOT NULL,
    customer_id VARCHAR2(36 CHAR) NOT NULL,
    amount NUMBER(19,2) NOT NULL,
    state VARCHAR2(24 CHAR) NOT NULL,
    CONSTRAINT payments_pk PRIMARY KEY (payment_id, created_at) USING INDEX LOCAL
) PARTITION BY RANGE (created_at)
INTERVAL (NUMTOYMINTERVAL(1, 'MONTH'))
(PARTITION p_before_2025 VALUES LESS THAN (DATE '2025-01-01'));

CREATE TABLE exceptions (
    payment_id VARCHAR2(36 CHAR) NOT NULL,
    created_at DATE NOT NULL,
    reason VARCHAR2(32 CHAR) NOT NULL,
    state VARCHAR2(16 CHAR) NOT NULL,
    reviewed_by VARCHAR2(80 CHAR),
    review_note VARCHAR2(500 CHAR),
    reviewed_at DATE,
    CONSTRAINT exceptions_pk PRIMARY KEY (payment_id, created_at) USING INDEX LOCAL,
    CONSTRAINT exceptions_state CHECK (state IN ('OPEN','APPROVED','REJECTED'))
) PARTITION BY RANGE (created_at)
INTERVAL (NUMTOYMINTERVAL(1, 'MONTH'))
(PARTITION p_before_2025 VALUES LESS THAN (DATE '2025-01-01'));

CREATE TABLE audit_log (
    audit_id NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    payment_id VARCHAR2(36 CHAR) NOT NULL REFERENCES payment_requests(payment_id),
    action VARCHAR2(32 CHAR) NOT NULL,
    actor VARCHAR2(80 CHAR) NOT NULL,
    detail VARCHAR2(500 CHAR),
    created_at DATE NOT NULL
);
CREATE INDEX audit_payment ON audit_log (payment_id, audit_id);

INSERT INTO customers VALUES ('DEMO-001', 'Alder Components');
INSERT INTO customers VALUES ('DEMO-002', 'Tidal Office Supply');
INSERT INTO limits VALUES ('DEMO-001', 1000, 500, 200);
INSERT INTO limits VALUES ('DEMO-002', 5000, 1500, 600);
