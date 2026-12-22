package keel;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Proves the books are right: reconciliation, and a hash chain over ledger entries and payment history. */
@Service
public class AuditService {
    static final String GENESIS = "0".repeat(64);
    private static final String ITEMS = """
            SELECT 'entry' AS kind, id AS item_id, concat_ws('|', id, payment_id, account_id, amount) AS body FROM entries
            UNION ALL
            SELECT 'event', id, concat_ws('|', id, payment_id, state, actor, snapshot) FROM payment_events""";

    public record Report(boolean ok, long sumOfBalances, long driftedAccounts, long wrongReservations,
                         long unbalancedPayments, long editedPayments, Long brokenSeal, long sealedItems, String head) {}

    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final TransactionTemplate snapshot;

    AuditService(JdbcClient db, PlatformTransactionManager manager) {
        this.db = db;
        this.tx = new TransactionTemplate(manager);
        this.snapshot = new TransactionTemplate(manager);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        snapshot.setReadOnly(true);
    }

    /** Sealing runs behind the payment path, so payments never queue for one shared chain. */
    public int seal() {
        return tx.execute(status -> {
            db.sql("SELECT pg_advisory_xact_lock(7001)").query().listOfRows();
            // "Not sealed yet", never "id above the last": a slow transaction can commit a lower id late.
            var items = db.sql("SELECT i.* FROM (" + ITEMS + ") i LEFT JOIN sealed s USING (kind, item_id) "
                    + "WHERE s.item_id IS NULL ORDER BY kind, item_id LIMIT 2000").query().listOfRows();
            if (items.isEmpty()) return 0;
            var last = db.sql("SELECT id, hash FROM seals ORDER BY id DESC LIMIT 1").query().listOfRows();
            long id = last.isEmpty() ? 1 : (Long) last.getFirst().get("id") + 1;
            String prev = last.isEmpty() ? GENESIS : (String) last.getFirst().get("hash");
            db.sql("INSERT INTO seals (id, prev_hash, hash, items) VALUES (?, ?, ?, ?)")
                    .params(id, prev, digest(prev, items), items.size()).update();
            for (var item : items)
                db.sql("INSERT INTO sealed (kind, item_id, seal_id) VALUES (?, ?, ?)")
                        .params(item.get("kind"), item.get("item_id"), id).update();
            return items.size();
        });
    }

    public Report verify() {
        return snapshot.execute(status -> {
            long total = count("SELECT coalesce(sum(balance), 0) FROM accounts");
            long drifted = count("SELECT count(*) FROM (SELECT a.id FROM accounts a LEFT JOIN entries e "
                    + "ON e.account_id = a.id GROUP BY a.id HAVING a.balance <> coalesce(sum(e.amount), 0)) x");
            long reserved = count("SELECT count(*) FROM (SELECT a.id FROM accounts a LEFT JOIN payments p ON "
                    + "p.from_account = a.id AND p.state IN ('HELD','SENDING','UNKNOWN') GROUP BY a.id "
                    + "HAVING a.reserved <> coalesce(sum(p.amount), 0)) x");
            long unbalanced = count("SELECT count(*) FROM payments p WHERE (p.state = 'POSTED') <> "
                    + "((SELECT count(*) FROM entries e WHERE e.payment_id = p.id AND abs(e.amount) = p.amount) = 2)");
            long edited = count("SELECT count(*) FROM payments p WHERE payment_snapshot(p) IS DISTINCT FROM "
                    + "(SELECT snapshot FROM payment_events e WHERE e.payment_id = p.id ORDER BY id DESC LIMIT 1)");

            String prev = GENESIS;
            Long broken = null;
            long checked = 0;
            var bySeal = db.sql("SELECT s.seal_id, i.* FROM sealed s JOIN (" + ITEMS + ") i USING (kind, item_id) "
                            + "ORDER BY s.seal_id, kind, item_id").query().listOfRows().stream()
                    .collect(java.util.stream.Collectors.groupingBy(r -> (Long) r.get("seal_id")));
            for (var seal : db.sql("SELECT * FROM seals ORDER BY id").query().listOfRows()) {
                var items = bySeal.getOrDefault((Long) seal.get("id"), List.of());
                if (!seal.get("prev_hash").equals(prev) || items.size() != (Integer) seal.get("items")
                        || !digest(prev, items).equals(seal.get("hash"))) {
                    broken = (Long) seal.get("id");
                    break;
                }
                prev = (String) seal.get("hash");
                checked += items.size();
            }
            boolean ok = total == 0 && drifted == 0 && reserved == 0 && unbalanced == 0 && edited == 0 && broken == null;
            return new Report(ok, total, drifted, reserved, unbalanced, edited, broken, checked, prev);
        });
    }

    private long count(String sql) {
        return db.sql(sql).query(Long.class).single();
    }

    private static String digest(String prev, List<Map<String, Object>> items) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update(prev.getBytes(StandardCharsets.UTF_8));
            for (var item : items)
                sha.update(("\n" + item.get("kind") + ":" + item.get("body")).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(sha.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Service
    @ConditionalOnProperty(name = "keel.workers", havingValue = "true")
    static class Schedule {
        private final AuditService audit;

        Schedule(AuditService audit) {
            this.audit = audit;
        }

        @Scheduled(fixedDelay = 1000)
        void run() {
            audit.seal();
        }
    }
}
