package keel;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.transaction.support.TransactionTemplate;

@RestController
@RequestMapping("/api")
class Api {
    record NewPayment(long fromAccount, Long toAccount, @Positive long amount, @Size(max = 140) String description,
                      @Size(max = 100) String beneficiary) {}
    record NewAccount(@NotBlank @Size(max = 100) String name, String owner) {}
    record Amount(@Positive long amount) {}
    record Decision(boolean approve) {}
    record Recommendation(@NotBlank String verdict, @NotBlank @Size(max = 2000) String rationale) {}
    record Promotion(@NotBlank String champion) {}
    record NewClient(@NotBlank @Size(max = 60) String name, @jakarta.validation.constraints.NotNull Caller.Role role) {}

    private final Store store;
    private final PaymentService payments;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final Clients clients;

    Api(Store store, PaymentService payments, AuditService audit, TransactionTemplate tx, Clients clients) {
        this.clients = clients;
        this.store = store;
        this.payments = payments;
        this.audit = audit;
        this.tx = tx;
    }

    @PostMapping("/payments")
    @ResponseStatus(HttpStatus.CREATED)
    Payment pay(@AuthenticationPrincipal Caller caller, @RequestHeader("Idempotency-Key") @Size(max = 200) String key,
                @Valid @RequestBody NewPayment body) {
        return payments.pay(caller, key, new PaymentService.Request(body.fromAccount(), body.toAccount(),
                body.amount(), body.description(), body.beneficiary())).forCustomer();
    }

    @GetMapping("/payments/{id}")
    Payment payment(@AuthenticationPrincipal Caller caller, @PathVariable UUID id) {
        Payment p = store.payment(id);
        if (caller.role() != Caller.Role.CUSTOMER) return p;
        // "Not found", so that nobody can probe for other people's payment ids.
        if (!p.createdBy().equals(caller.name())) throw ApiException.notFound("payment " + id);
        return p.forCustomer();
    }

    @GetMapping("/accounts")
    List<Account> accounts(@AuthenticationPrincipal Caller caller) {
        return store.accounts(caller.role() == Caller.Role.CUSTOMER ? caller.name() : null);
    }

    @GetMapping("/accounts/{id}")
    Account account(@AuthenticationPrincipal Caller caller, @PathVariable long id) {
        Account a = store.account(id);
        if (caller.role() == Caller.Role.CUSTOMER && !caller.name().equals(a.ownerClient()))
            throw ApiException.notFound("account " + id);
        return a;
    }

    @GetMapping("/accounts/{id}/payments")
    List<Payment> history(@AuthenticationPrincipal Caller caller, @PathVariable long id) {
        account(caller, id);
        var list = store.payments("WHERE from_account = ? OR to_account = ? ORDER BY created_at DESC LIMIT 50", id, id);
        return caller.role() == Caller.Role.CUSTOMER ? list.stream().map(Payment::forCustomer).toList() : list;
    }

    /** Shows the new key once. An existing client's key is replaced, but its role never changes. */
    @PostMapping("/admin/clients")
    Map<String, String> client(@Valid @RequestBody NewClient body) {
        return Map.of("name", body.name(), "key", clients.create(body.name(), body.role()));
    }

    @PostMapping("/admin/accounts")
    @ResponseStatus(HttpStatus.CREATED)
    Account open(@Valid @RequestBody NewAccount body) {
        long id = store.db.sql("INSERT INTO accounts (name, owner_client) VALUES (?, ?) RETURNING id")
                .params(body.name(), body.owner()).query(Long.class).single();
        return store.account(id);
    }

    @PostMapping("/admin/accounts/{id}/deposits")
    @ResponseStatus(HttpStatus.CREATED)
    Payment deposit(@AuthenticationPrincipal Caller caller, @PathVariable long id,
                    @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody Amount body) {
        return payments.deposit(caller, key, id, body.amount());
    }

    @GetMapping("/review/queue")
    Map<String, Object> queue(@RequestParam(defaultValue = "0") int page) {
        var held = store.payments("WHERE state = 'HELD' ORDER BY risk_score DESC, created_at LIMIT 20 OFFSET ?",
                Math.max(page, 0) * 20);
        long total = store.db.sql("SELECT count(*) FROM payments WHERE state = 'HELD'").query(Long.class).single();
        var advice = held.isEmpty() ? List.of() : store.db.sql("SELECT DISTINCT ON (payment_id) payment_id, verdict, "
                        + "rationale, author FROM recommendations WHERE payment_id IN (:ids) ORDER BY payment_id, id DESC")
                .param("ids", held.stream().map(Payment::id).toList()).query().listOfRows();
        var ids = held.stream().flatMap(p -> java.util.stream.Stream.of(p.fromAccount(), p.toAccount())).distinct().toList();
        var names = ids.isEmpty() ? List.of() : store.db.sql("SELECT id, name FROM accounts WHERE id IN (:ids)")
                .param("ids", ids).query().listOfRows();
        return Map.of("total", total, "items", held, "recommendations", advice, "accounts", names);
    }

    @PostMapping("/payments/{id}/decision")
    Payment decide(@AuthenticationPrincipal Caller caller, @PathVariable UUID id, @RequestBody Decision body) {
        return payments.decide(caller, id, body.approve());
    }

    @PostMapping("/payments/{id}/recommendation")
    void recommend(@AuthenticationPrincipal Caller caller, @PathVariable UUID id,
                   @Valid @RequestBody Recommendation body) {
        if (!List.of("approve", "reject", "unsure").contains(body.verdict()))
            throw ApiException.invalid("verdict must be approve, reject or unsure");
        if (!store.payment(id).state().equals("HELD"))
            throw ApiException.conflict("not_held", "that payment is not waiting for review");
        store.db.sql("INSERT INTO recommendations (payment_id, verdict, rationale, author) VALUES (?, ?, ?, ?)")
                .params(id, body.verdict(), body.rationale(), caller.name()).update();
    }

    /** Everything that has happened to one payment, for the staff drawer and the walkthrough. */
    @GetMapping("/review/journey/{id}")
    Map<String, Object> journey(@PathVariable UUID id) {
        Payment p = store.payment(id);
        var events = store.db.sql("""
                SELECT e.state, e.actor, to_char(e.created_at AT TIME ZONE 'Asia/Kolkata', 'DD Mon, HH24:MI:SS') AS at,
                       EXISTS (SELECT 1 FROM sealed s WHERE s.kind = 'event' AND s.item_id = e.id) AS sealed
                FROM payment_events e WHERE e.payment_id = ? ORDER BY e.id""").param(id).query().listOfRows();
        var entries = store.db.sql("SELECT a.name, e.amount FROM entries e JOIN accounts a ON a.id = e.account_id "
                + "WHERE e.payment_id = ? ORDER BY e.amount").param(id).query().listOfRows();
        var outbox = store.db.sql("SELECT count(*) AS queued, count(a.event_id) AS delivered FROM outbox o "
                + "LEFT JOIN activity a ON a.event_id = o.id WHERE o.payment_id = ?").param(id).query().singleRow();
        var names = store.db.sql("SELECT (SELECT name FROM accounts WHERE id = ?) AS sender, "
                + "(SELECT name FROM accounts WHERE id = ?) AS recipient")
                .params(p.fromAccount(), p.toAccount()).query().singleRow();
        return Map.of("payment", p, "events", events, "entries", entries, "messages", outbox, "names", names);
    }

    @GetMapping("/graph")
    Map<String, Object> graph(@RequestParam(defaultValue = "120") int limit) {
        var recent = store.payments("WHERE from_account <> (SELECT id FROM accounts WHERE kind = 'CASH') "
                + "ORDER BY created_at DESC LIMIT ?", Math.clamp(limit, 1, 300));
        var ids = recent.stream().flatMap(p -> java.util.stream.Stream.of(p.fromAccount(), p.toAccount()))
                .distinct().toList();
        var nodes = ids.isEmpty() ? List.of() : store.db.sql("SELECT id, name, kind FROM accounts WHERE id IN (:ids)")
                .param("ids", ids).query().listOfRows();
        return Map.of("nodes", nodes, "payments", recent);
    }

    @GetMapping("/overview")
    Map<String, Object> overview() {
        var states = store.db.sql("SELECT state, count(*) AS n FROM payments GROUP BY state").query().listOfRows();
        var queues = store.db.sql("SELECT (SELECT count(*) FROM outbox WHERE published_at IS NULL) AS queued_events, "
                + "(SELECT count(*) FROM activity) AS delivered_events").query().singleRow();
        var money = store.db.sql("""
                SELECT (SELECT coalesce(sum(balance), 0)::bigint FROM accounts WHERE kind = 'CUSTOMER') AS held_for_customers,
                       (SELECT count(*) FROM accounts WHERE kind = 'CUSTOMER') AS accounts,
                       (SELECT coalesce(sum(amount), 0)::bigint FROM payments WHERE state = 'HELD') AS on_hold""")
                .query().singleRow();
        var daily = store.db.sql("""
                SELECT to_char(d, 'DD Mon') AS day, coalesce(sum(p.amount), 0)::bigint AS amount, count(p.id) AS n
                FROM generate_series((now() AT TIME ZONE 'Asia/Kolkata')::date - 13,
                                     (now() AT TIME ZONE 'Asia/Kolkata')::date, interval '1 day') d
                LEFT JOIN payments p ON p.state = 'POSTED' AND (p.created_at AT TIME ZONE 'Asia/Kolkata')::date = d::date
                     AND p.from_account <> (SELECT id FROM accounts WHERE kind = 'CASH')
                GROUP BY d ORDER BY d""").query().listOfRows();
        return Map.of("states", states, "queues", queues, "money", money, "daily", daily);
    }

    @GetMapping("/audit")
    AuditService.Report audit() {
        return audit.verify();
    }

    @GetMapping("/models")
    Map<String, Object> models() {
        var roles = store.db.sql("SELECT champion, challenger FROM model_roles").query().singleRow();
        var shadow = store.db.sql("""
                SELECT count(*) AS scored,
                  count(*) FILTER (WHERE (risk_score >= 0 AND state = 'HELD') AND shadow_flag) AS both_flag,
                  count(*) FILTER (WHERE decided_by IS NULL AND state <> 'HELD' AND shadow_flag) AS only_challenger,
                  count(*) FILTER (WHERE (state = 'HELD' OR decided_by IS NOT NULL) AND NOT shadow_flag) AS only_champion,
                  count(*) FILTER (WHERE state = 'REJECTED') AS confirmed_bad,
                  count(*) FILTER (WHERE state = 'REJECTED' AND shadow_flag) AS challenger_caught
                FROM payments WHERE shadow_model IS NOT NULL""").query().singleRow();
        var pending = store.db.sql("SELECT * FROM approvals WHERE approved_by IS NULL ORDER BY id").query().listOfRows();
        return Map.of("roles", roles, "shadow", shadow, "pending", pending);
    }

    @PostMapping("/models/promotions")
    void requestPromotion(@AuthenticationPrincipal Caller caller, @Valid @RequestBody Promotion body) {
        if (!List.of("logistic", "boosted").contains(body.champion())) throw ApiException.invalid("unknown model");
        store.db.sql("INSERT INTO approvals (champion, requested_by) VALUES (?, ?)")
                .params(body.champion(), caller.name()).update();
    }

    @PostMapping("/models/promotions/{id}/approve")
    void approvePromotion(@AuthenticationPrincipal Caller caller, @PathVariable long id) {
        tx.executeWithoutResult(status -> {
            var row = store.db.sql("SELECT * FROM approvals WHERE id = ? AND approved_by IS NULL FOR UPDATE")
                    .param(id).query().listOfRows();
            if (row.isEmpty()) throw ApiException.notFound("pending request " + id);
            if (row.getFirst().get("requested_by").equals(caller.name()))
                throw ApiException.forbidden("a second person must approve");
            String champion = (String) row.getFirst().get("champion");
            store.db.sql("UPDATE approvals SET approved_by = ? WHERE id = ?").params(caller.name(), id).update();
            store.db.sql("UPDATE model_roles SET champion = ?, challenger = ?")
                    .params(champion, champion.equals("logistic") ? "boosted" : "logistic").update();
        });
    }

    @RestControllerAdvice
    static class Errors {
        @ExceptionHandler(ApiException.class)
        ResponseEntity<Map<String, String>> handle(ApiException e) {
            return ResponseEntity.status(e.status).body(Map.of("error", e.code, "message", e.getMessage()));
        }
    }
}
