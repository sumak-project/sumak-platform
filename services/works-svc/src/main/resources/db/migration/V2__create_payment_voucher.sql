-- SCRUM-364: payment voucher of the choreographed funds saga (ADR-0010), works side.
-- Applied migrations are never edited; recovery is roll-forward only.
-- Scoped exceptions: no approval step (approvePaymentVoucher), no FundsReleased compensation, no
-- payment execution; no cross-service FKs (work_id is local, line and request refs are not).

-- Consumer deduplication of FundsReserved / FundsRejected, in the shape of the shared JdbcInbox
-- (event id, event type, SHA-256 digest of the received bytes).
CREATE TABLE inbox_event (
    event_id UUID PRIMARY KEY,
    event_type VARCHAR(100) NOT NULL,
    payload_digest VARCHAR(64) NOT NULL,
    received_at TIMESTAMPTZ NOT NULL
);

-- One voucher per certificate and per request_ref (the idempotency key of the registration).
-- Amounts are exact USD. State moves once: PENDING_FUNDS -> FUNDS_RESERVED | FUNDS_REJECTED.
CREATE TABLE payment_voucher (
    certificate_ref UUID PRIMARY KEY,
    work_id UUID NOT NULL,
    line_ref UUID NOT NULL,
    request_ref UUID NOT NULL,
    claimed_amount NUMERIC(18,2) NOT NULL,
    state VARCHAR(20) NOT NULL DEFAULT 'PENDING_FUNDS',
    commitment_ref UUID,
    reason_code VARCHAR(40),
    registered_by UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT uq_payment_voucher_request UNIQUE (request_ref),
    CONSTRAINT fk_payment_voucher_work FOREIGN KEY (work_id) REFERENCES public_work (id),
    CONSTRAINT ck_payment_voucher_amount CHECK (claimed_amount > 0),
    CONSTRAINT ck_payment_voucher_state CHECK (
        state IN ('PENDING_FUNDS', 'FUNDS_RESERVED', 'FUNDS_REJECTED')),
    CONSTRAINT ck_payment_voucher_decision CHECK (
        (state = 'FUNDS_RESERVED') = (commitment_ref IS NOT NULL)
        AND (state = 'FUNDS_REJECTED') = (reason_code IS NOT NULL)),
    CONSTRAINT ck_payment_voucher_version CHECK (row_version > 0)
);

CREATE INDEX ix_payment_voucher_work ON payment_voucher (work_id, state);
