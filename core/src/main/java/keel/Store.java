package keel;

import io.micrometer.core.instrument.MeterRegistry;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Every read and write of accounts and payments. Plain SQL, so the locks are visible. */
@Component
public class Store {
    final JdbcClient db;
    private final JsonMapper json;

    private final MeterRegistry metrics;

    Store(JdbcClient db, JsonMapper json, MeterRegistry metrics) {
        this.metrics = metrics;
        this.db = db;
        this.json = json;
    }

    static OffsetDateTime time(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    Account account(long id) {
        return db.sql("SELECT * FROM accounts WHERE id = ?").param(id).query(this::mapAccount).optional()
                .orElseThrow(() -> ApiException.notFound("account " + id));
    }

    List<Account> accounts(String ownerOrNull) {
        return db.sql("SELECT * FROM accounts WHERE CAST(:o AS text) IS NULL OR owner_client = :o ORDER BY id LIMIT 500")
                .param("o", ownerOrNull).query(this::mapAccount).list();
    }

    long bankAccount(String kind) {
        return db.sql("SELECT id FROM accounts WHERE kind = ?").param(kind).query(Long.class).single();
    }

    /** Lock in id order, so that A to B and B to A at the same moment queue instead of deadlocking. */
    void lock(long a, long b) {
        db.sql("SELECT id FROM accounts WHERE id IN (?, ?) ORDER BY id FOR NO KEY UPDATE")
                .param(Math.min(a, b)).param(Math.max(a, b)).query(Long.class).list();
    }

    Payment payment(UUID id) {
        return findPayment(id, "").orElseThrow(() -> ApiException.notFound("payment " + id));
    }

    Payment lockPayment(UUID id) {
        return findPayment(id, " FOR UPDATE").orElseThrow(() -> ApiException.notFound("payment " + id));
    }

    private java.util.Optional<Payment> findPayment(UUID id, String suffix) {
        return db.sql("SELECT * FROM payments WHERE id = ?" + suffix).param(id).query(this::mapPayment).optional();
    }

    List<Payment> payments(String where, Object... params) {
        return db.sql("SELECT * FROM payments " + where).params(params).query(this::mapPayment).list();
    }

    Account mapAccount(ResultSet r, int row) throws SQLException {
        return new Account(r.getLong("id"), r.getString("name"), r.getString("owner_client"), r.getString("kind"),
                r.getLong("balance"), r.getLong("reserved"), instant(r, "created_at"));
    }

    Payment mapPayment(ResultSet r, int row) throws SQLException {
        return new Payment(r.getObject("id", UUID.class), r.getLong("from_account"), r.getLong("to_account"),
                r.getLong("amount"), r.getString("description"), r.getString("beneficiary"), r.getString("state"),
                r.getObject("risk_score", Double.class), r.getString("model"),
                r.getObject("shadow_score", Double.class), r.getString("shadow_model"),
                r.getObject("shadow_flag", Boolean.class),
                Arrays.asList(json.readValue(r.getString("reasons"), Payment.Reason[].class)),
                r.getString("created_by"), instant(r, "created_at"), r.getString("decided_by"), r.getInt("attempts"));
    }

    private static Instant instant(ResultSet r, String column) throws SQLException {
        OffsetDateTime value = r.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    /** Record what a payment looks like now, and queue the event, in the caller's transaction. */
    Payment record(UUID id, String actor) {
        db.sql("INSERT INTO payment_events (payment_id, state, actor, snapshot) "
                        + "SELECT p.id, p.state, ?, payment_snapshot(p) FROM payments p WHERE p.id = ?")
                .param(actor).param(id).update();
        Payment p = payment(id);
        metrics.counter("keel.payment.transitions", "state", p.state()).increment();
        db.sql("INSERT INTO outbox (payment_id, payload) VALUES (?, ?)").param(id)
                .param(json.writeValueAsString(java.util.Map.of("paymentId", id.toString(), "state", p.state(),
                        "from", p.fromAccount(), "to", p.toAccount(), "amount", p.amount())))
                .update();
        return p;
    }

    void post(Payment p) {
        move(p.id(), p.fromAccount(), -p.amount());
        move(p.id(), p.toAccount(), p.amount());
    }

    private void move(UUID payment, long account, long amount) {
        db.sql("INSERT INTO entries (payment_id, account_id, amount) VALUES (?, ?, ?)")
                .param(payment).param(account).param(amount).update();
        db.sql("UPDATE accounts SET balance = balance + ? WHERE id = ?").param(amount).param(account).update();
    }

    void reserve(long account, long amount) {
        db.sql("UPDATE accounts SET reserved = reserved + ? WHERE id = ?").param(amount).param(account).update();
    }
}
