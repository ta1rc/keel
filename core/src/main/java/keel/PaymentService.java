package keel;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@Service
public class PaymentService {
    public static final long MAX_AMOUNT = 1_000_000_000_000L;

    public record Request(long from, Long to, long amount, String description, String beneficiary) {}

    private final Store store;
    private final TransactionTemplate tx;
    private final FraudClient fraud;
    private final JsonMapper json;

    PaymentService(Store store, TransactionTemplate tx, FraudClient fraud, JsonMapper json) {
        this.store = store;
        this.tx = tx;
        this.fraud = fraud;
        this.json = json;
    }

    /** A customer paying from their own account, to an account here or to another bank. */
    public Payment pay(Caller caller, String key, Request r) {
        return pay(caller, key, r, Instant.now());
    }

    Payment pay(Caller caller, String key, Request r, Instant at) {
        if (r.amount() <= 0 || r.amount() > MAX_AMOUNT) throw ApiException.invalid("amount is out of range");
        boolean external = r.beneficiary() != null && !r.beneficiary().isBlank();
        if (external == (r.to() != null)) throw ApiException.invalid("give either a recipient account or a beneficiary");

        Account source = store.account(r.from());
        // The bank's own accounts have no owner, so no customer can ever spend from them.
        if (!caller.name().equals(source.ownerClient())) throw ApiException.forbidden("that is not your account");
        long to = external ? store.bankAccount("CLEARING") : r.to();
        Account target = store.account(to);
        if (!external && !target.kind().equals("CUSTOMER")) throw ApiException.invalid("cannot pay a bank account");
        if (to == r.from()) throw ApiException.invalid("sender and recipient must differ");

        Trace.step("api", "Checked who is asking", caller.name() + " owns account " + r.from());

        String hash = hash(r);
        Optional<Payment> earlier = replay(caller.name(), key, hash);
        if (earlier.isPresent()) {
            Trace.step("db", "Seen this request before", "Returned the first result. No money moved again.");
            return earlier.get();
        }
        Trace.step("db", "Looked up the request key", "New request");

        // Score before taking locks: a slow fraud service must not make accounts wait.
        var roles = store.db.sql("SELECT champion, challenger FROM model_roles").query().singleRow();
        var signals = features(source, target, r.amount(), at, external ? r.beneficiary() : null);
        Trace.step("db", "Gathered fraud signals", "New payee: " + (signals.get("new_payee") == 1 ? "yes" : "no")
                + ", share of balance: " + Math.round(signals.get("drains_account") * 100) + "%");
        var verdict = fraud.score(signals, (String) roles.get("champion"), (String) roles.get("challenger"));
        Trace.step("fraud", "Scored the risk", verdict.champion().model() + " says "
                + Math.round(verdict.champion().score() * 100) + "%, "
                + (verdict.champion().flagged() ? "above the line, so hold it" : "below the line, so allow it"));

        return tx.execute(status -> {
            UUID id = UUID.randomUUID();
            // A concurrent duplicate waits on this unique index until we commit, then replays our result.
            int claimed = store.db.sql("INSERT INTO idempotency_keys (client, key, request_hash, payment_id) "
                            + "VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING")
                    .param(caller.name()).param(key).param(hash).param(id).update();
            if (claimed == 0) return replay(caller.name(), key, hash).orElseThrow();

            Trace.step("db", "Opened a transaction and claimed the key", "A duplicate arriving now would wait here");
            store.lock(r.from(), to);
            Trace.step("db", "Locked both accounts", "Lowest id first, so two payments cannot deadlock");
            Account locked = store.account(r.from());
            if (locked.available() < r.amount())
                throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "insufficient_funds",
                        "available balance is too low");

            Trace.step("db", "Checked the money is there", "Available: " + java.text.NumberFormat.getCurrencyInstance(java.util.Locale.of("en", "IN"))
                    .format(java.math.BigDecimal.valueOf(locked.available(), 2)));
            var champion = verdict.champion();
            var shadow = verdict.challenger();
            String state = champion.flagged() ? "HELD" : external ? "SENDING" : "POSTED";
            store.db.sql("INSERT INTO payments (id, from_account, to_account, amount, description, beneficiary, state, "
                            + "risk_score, model, shadow_score, shadow_model, shadow_flag, reasons, created_by, "
                            + "created_at, next_attempt_at) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?)")
                    .params(id, r.from(), to, r.amount(), r.description() == null ? "" : r.description(),
                            external ? r.beneficiary() : null, state, champion.score(), champion.model(),
                            shadow == null ? null : shadow.score(), shadow == null ? null : shadow.model(),
                            shadow == null ? null : shadow.flagged(), json.writeValueAsString(champion.reasons()),
                            caller.name(), Store.time(at), state.equals("SENDING") ? Store.time(Instant.now()) : null)
                    .update();
            if (state.equals("POSTED")) store.post(store.payment(id));
            else store.reserve(r.from(), r.amount());
            Trace.step("db", state.equals("POSTED") ? "Wrote two ledger entries" : "Reserved the money",
                    state.equals("POSTED") ? "One takes, one gives, and together they add to zero"
                            : "It cannot be spent twice while we wait");
            var saved = store.record(id, caller.name());
            Trace.step("db", "Queued the event and committed", "All of this is saved together, or none of it");
            return saved;
        });
    }

    /** Money arriving from outside. Only an administrator can do this. */
    public Payment deposit(Caller caller, String key, long account, long amount) {
        if (amount <= 0 || amount > MAX_AMOUNT) throw ApiException.invalid("amount is out of range");
        Account target = store.account(account);
        if (!target.kind().equals("CUSTOMER")) throw ApiException.invalid("cannot deposit to a bank account");
        long cash = store.bankAccount("CASH");
        String hash = hash(new Request(cash, account, amount, "deposit", null));
        return tx.execute(status -> {
            UUID id = UUID.randomUUID();
            int claimed = store.db.sql("INSERT INTO idempotency_keys (client, key, request_hash, payment_id) "
                            + "VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING")
                    .param(caller.name()).param(key).param(hash).param(id).update();
            if (claimed == 0) return replay(caller.name(), key, hash).orElseThrow();
            store.lock(cash, account);
            store.db.sql("INSERT INTO payments (id, from_account, to_account, amount, description, state, created_by, "
                            + "created_at) VALUES (?, ?, ?, ?, 'deposit', 'POSTED', ?, now())")
                    .params(id, cash, account, amount, caller.name()).update();
            store.post(store.payment(id));
            return store.record(id, caller.name());
        });
    }

    /** An analyst releases or rejects a held payment. */
    public Payment decide(Caller analyst, UUID id, boolean approve) {
        return tx.execute(status -> {
            Payment p = store.lockPayment(id);
            if (!p.state().equals("HELD")) throw ApiException.conflict("already_decided", "payment is " + p.state());
            if (p.createdBy().equals(analyst.name()))
                throw ApiException.forbidden("you cannot decide your own payment");
            store.lock(p.fromAccount(), p.toAccount());
            boolean external = p.beneficiary() != null;
            String state = !approve ? "REJECTED" : external ? "SENDING" : "POSTED";
            if (!state.equals("SENDING")) store.reserve(p.fromAccount(), -p.amount());
            if (state.equals("POSTED")) store.post(p);
            store.db.sql("UPDATE payments SET state = ?, decided_by = ?, next_attempt_at = ? WHERE id = ?")
                    .params(state, analyst.name(), state.equals("SENDING") ? Store.time(Instant.now()) : null, id)
                    .update();
            return store.record(id, analyst.name());
        });
    }

    Map<String, Double> features(Account source, Account target, long amount, Instant at, String beneficiary) {
        boolean external = beneficiary != null;
        long s = source.id(), t = target.id();
        String completed = "state IN ('POSTED','SENDING','UNKNOWN')";
        List<Features.Past> sent = past("to_account", "from_account", s, at, Duration.ofDays(30), completed);
        int attempts = past("to_account", "from_account", s, at, Duration.ofHours(1), "true").size();
        // The clearing account stands for every other bank, so its own history says nothing about the payee.
        List<Features.Past> in = external ? List.of() : past("from_account", "to_account", t, at, Duration.ofHours(24), "true");
        List<Features.Past> out = external ? List.of() : past("to_account", "from_account", t, at, Duration.ofHours(24), completed);
        boolean paidBefore = store.db.sql("SELECT EXISTS (SELECT 1 FROM payments WHERE from_account = ? "
                        + "AND to_account = ? AND beneficiary IS NOT DISTINCT FROM CAST(? AS text) AND created_at < ? "
                        + "AND " + completed + ")")
                .params(s, t, beneficiary, Store.time(at)).query(Boolean.class).single();
        return Features.of(new Features.Context(s, amount, source.available(), at,
                external ? Instant.EPOCH : target.createdAt(), sent, attempts, in, out, paidBefore));
    }

    private List<Features.Past> past(String other, String mine, long account, Instant at, Duration window, String filter) {
        return store.db.sql("SELECT p." + other + " AS other, p.amount, p.created_at FROM payments p "
                        + "JOIN accounts a ON a.id = p." + other + " WHERE p." + mine + " = ? AND a.kind <> 'CASH' "
                        + "AND p.created_at < ? AND p.created_at >= ? AND " + filter)
                .params(account, Store.time(at), Store.time(at.minus(window)))
                .query((r, n) -> new Features.Past(r.getLong("other"), r.getLong("amount"),
                        r.getTimestamp("created_at").toInstant()))
                .list();
    }

    private Optional<Payment> replay(String client, String key, String hash) {
        var saved = store.db.sql("SELECT request_hash, payment_id FROM idempotency_keys WHERE client = ? AND key = ?")
                .param(client).param(key).query().listOfRows();
        if (saved.isEmpty()) return Optional.empty();
        if (!saved.getFirst().get("request_hash").equals(hash))
            throw ApiException.conflict("idempotency_key_reused", "this key was used for a different payment");
        return Optional.of(store.payment((UUID) saved.getFirst().get("payment_id")));
    }

    private String hash(Request r) {
        try {
            byte[] bytes = json.writeValueAsString(r).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
