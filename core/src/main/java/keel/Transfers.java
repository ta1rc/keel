package keel;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

/**
 * Payments to another bank. The hard case is silence: the bank may or may not have the money. Such a
 * payment is UNKNOWN, the funds stay reserved, and we keep asking until there is a definite answer.
 * It is never refunded or resent on a guess.
 */
@Service
public class Transfers {
    record Reply(String status) {}

    private final Store store;
    private final TransactionTemplate tx;
    private final RestClient partner;

    Transfers(Store store, TransactionTemplate tx, @Value("${keel.partner-url}") String url,
              @Value("${keel.partner-timeout-ms}") int timeout) {
        this.store = store;
        this.tx = tx;
        var factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build());
        factory.setReadTimeout(Duration.ofMillis(timeout));
        this.partner = RestClient.builder().baseUrl(url).requestFactory(factory).build();
    }

    /** Claim due payments, commit, and only then use the network, so that no lock waits on the partner. */
    public int drive() {
        List<Payment> due = tx.execute(status -> store.payments(
                "WHERE id IN (SELECT id FROM payments WHERE state IN ('SENDING','UNKNOWN') AND next_attempt_at <= now() "
                        + "ORDER BY next_attempt_at LIMIT 10 FOR UPDATE SKIP LOCKED)"));
        for (Payment p : due) {
            int leased = store.db.sql("UPDATE payments SET attempts = attempts + 1, next_attempt_at = now() "
                            + "+ interval '30 seconds' WHERE id = ? AND attempts = ?")
                    .param(p.id()).param(p.attempts()).update();
            if (leased == 1) attempt(p);
        }
        return due.size();
    }

    private void attempt(Payment p) {
        String answer;
        try {
            // After silence, ask before sending again.
            answer = p.state().equals("UNKNOWN") ? enquire(p.id()) : "NOT_FOUND";
            if (answer.equals("NOT_FOUND")) answer = submit(p);
        } catch (RuntimeException silence) {
            answer = "UNKNOWN";
        }
        resolve(p.id(), answer, Math.min(30, 1 << Math.min(p.attempts(), 5)));
    }

    private String submit(Payment p) {
        return partner.post().uri("/transfers")
                .body(Map.of("reference", p.id(), "message", Iso20022.pacs008(p)))
                .retrieve().body(Reply.class).status();
    }

    private String enquire(UUID id) {
        return partner.get().uri("/transfers/{id}", id).retrieve().body(Reply.class).status();
    }

    void resolve(UUID id, String answer, int retrySeconds) {
        tx.executeWithoutResult(status -> {
            Payment p = store.lockPayment(id);
            if (!p.state().equals("SENDING") && !p.state().equals("UNKNOWN")) return; // already settled
            switch (answer) {
                case "ACCEPTED" -> {
                    store.lock(p.fromAccount(), p.toAccount());
                    store.reserve(p.fromAccount(), -p.amount());
                    store.post(p);
                    finish(id, "POSTED");
                }
                case "REJECTED" -> {
                    store.reserve(p.fromAccount(), -p.amount());
                    finish(id, "FAILED");
                }
                default -> {
                    boolean changed = !p.state().equals("UNKNOWN");
                    store.db.sql("UPDATE payments SET state = 'UNKNOWN', next_attempt_at = now() "
                            + "+ make_interval(secs => ?) WHERE id = ?").params(retrySeconds, id).update();
                    if (changed) store.record(id, "system");
                }
            }
        });
    }

    private void finish(UUID id, String state) {
        store.db.sql("UPDATE payments SET state = ?, next_attempt_at = NULL WHERE id = ?").params(state, id).update();
        store.record(id, "system");
    }

    @Service
    @ConditionalOnProperty(name = "keel.workers", havingValue = "true")
    static class Schedule {
        private final Transfers transfers;

        Schedule(Transfers transfers) {
            this.transfers = transfers;
        }

        @Scheduled(fixedDelay = 500)
        void run() {
            transfers.drive();
        }
    }
}
