-- Money is whole paise in a bigint. Floating point never touches a balance.
CREATE TABLE clients (
    name     text PRIMARY KEY,
    key_hash text NOT NULL UNIQUE,
    role     text NOT NULL CHECK (role IN ('CUSTOMER','ANALYST','ADMIN','INVESTIGATOR'))
);

CREATE TABLE accounts (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name         text        NOT NULL,
    owner_client text        REFERENCES clients,
    kind         text        NOT NULL DEFAULT 'CUSTOMER' CHECK (kind IN ('CUSTOMER','CASH','CLEARING')),
    balance      bigint      NOT NULL DEFAULT 0,
    reserved     bigint      NOT NULL DEFAULT 0 CHECK (reserved >= 0),
    created_at   timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT no_overdraft CHECK (kind <> 'CUSTOMER' OR balance - reserved >= 0),
    CONSTRAINT bank_accounts_have_no_owner CHECK (kind = 'CUSTOMER' OR owner_client IS NULL)
);
CREATE UNIQUE INDEX one_bank_account_per_kind ON accounts (kind) WHERE kind <> 'CUSTOMER';
INSERT INTO accounts (name, kind) VALUES ('External cash', 'CASH'), ('Interbank clearing', 'CLEARING');

CREATE TABLE payments (
    id              uuid PRIMARY KEY,
    from_account    bigint      NOT NULL REFERENCES accounts,
    to_account      bigint      NOT NULL REFERENCES accounts,
    amount          bigint      NOT NULL CHECK (amount > 0),
    description     text        NOT NULL DEFAULT '',
    beneficiary     text,
    state           text        NOT NULL CHECK (state IN ('POSTED','HELD','REJECTED','SENDING','UNKNOWN','FAILED')),
    risk_score      double precision,
    model           text,
    shadow_score    double precision,
    shadow_model    text,
    shadow_flag     boolean,
    reasons         jsonb       NOT NULL DEFAULT '[]',
    created_by      text        NOT NULL,
    created_at      timestamptz NOT NULL,
    decided_by      text,
    attempts        int         NOT NULL DEFAULT 0,
    next_attempt_at timestamptz,
    CHECK (from_account <> to_account)
);
CREATE INDEX payments_from ON payments (from_account, created_at DESC);
CREATE INDEX payments_to   ON payments (to_account, created_at DESC);
CREATE INDEX payments_held ON payments (created_at) WHERE state = 'HELD';
CREATE INDEX payments_due  ON payments (next_attempt_at) WHERE state IN ('SENDING','UNKNOWN');

CREATE TABLE entries (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    payment_id uuid        NOT NULL REFERENCES payments,
    account_id bigint      NOT NULL REFERENCES accounts,
    amount     bigint      NOT NULL CHECK (amount <> 0),
    UNIQUE (payment_id, account_id)
);
CREATE INDEX entries_account ON entries (account_id);

-- One row for every change to a payment, so edits to the payment table can be detected.
CREATE TABLE payment_events (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    payment_id uuid        NOT NULL REFERENCES payments,
    state      text        NOT NULL,
    actor      text        NOT NULL,
    snapshot   text        NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX events_payment ON payment_events (payment_id, id DESC);

CREATE FUNCTION payment_snapshot(p payments) RETURNS text LANGUAGE sql STABLE AS $$
    SELECT concat_ws('|', p.from_account, p.to_account, p.amount, p.state, p.description, p.beneficiary,
                     p.risk_score, p.model, p.reasons, p.created_by, p.decided_by)
$$;

CREATE FUNCTION assert_payment_balances() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (SELECT sum(amount) FROM entries WHERE payment_id = NEW.payment_id) <> 0 THEN
        RAISE EXCEPTION 'payment % does not balance', NEW.payment_id USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER entries_balance AFTER INSERT ON entries
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION assert_payment_balances();

CREATE FUNCTION forbid_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% is append only', TG_TABLE_NAME USING ERRCODE = 'insufficient_privilege';
END $$;
CREATE TRIGGER entries_append_only BEFORE UPDATE OR DELETE OR TRUNCATE ON entries
    FOR EACH STATEMENT EXECUTE FUNCTION forbid_change();
CREATE TRIGGER events_append_only BEFORE UPDATE OR DELETE OR TRUNCATE ON payment_events
    FOR EACH STATEMENT EXECUTE FUNCTION forbid_change();

CREATE TABLE idempotency_keys (
    client       text NOT NULL,
    key          text NOT NULL,
    request_hash text NOT NULL,
    payment_id   uuid NOT NULL,
    PRIMARY KEY (client, key)
);

CREATE TABLE outbox (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    payment_id   uuid        NOT NULL,
    payload      text        NOT NULL,
    published_at timestamptz
);
CREATE INDEX outbox_due ON outbox (id) WHERE published_at IS NULL;

-- Written by the Kafka consumer. The primary key makes redelivery harmless.
CREATE TABLE activity (
    event_id    bigint PRIMARY KEY,
    payload     text        NOT NULL,
    received_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE seals (
    id        bigint PRIMARY KEY,
    prev_hash text   NOT NULL,
    hash      text   NOT NULL,
    items     int    NOT NULL
);
CREATE TABLE sealed (
    kind    text   NOT NULL,
    item_id bigint NOT NULL,
    seal_id bigint NOT NULL REFERENCES seals,
    PRIMARY KEY (kind, item_id)
);
CREATE INDEX sealed_by_seal ON sealed (seal_id);

CREATE TABLE model_roles (
    only_row   boolean PRIMARY KEY DEFAULT true CHECK (only_row),
    champion   text NOT NULL,
    challenger text NOT NULL
);
INSERT INTO model_roles (champion, challenger) VALUES ('logistic', 'boosted');

-- Maker-checker: the person who asks for a change cannot be the one who approves it.
CREATE TABLE approvals (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    champion     text        NOT NULL,
    requested_by text        NOT NULL,
    approved_by  text,
    created_at   timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT four_eyes CHECK (approved_by <> requested_by)
);

CREATE TABLE recommendations (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    payment_id uuid NOT NULL REFERENCES payments,
    verdict    text NOT NULL CHECK (verdict IN ('approve','reject','unsure')),
    rationale  text NOT NULL,
    author     text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);

-- The partner bank's own records. A real one would be in another company's database.
CREATE TABLE partner_transfers (
    reference uuid PRIMARY KEY,
    status    text NOT NULL,
    message   text NOT NULL
);
