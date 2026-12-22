package keel;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A stand-in for another bank. When flaky it does the worst thing a real one does: it accepts the
 * money and then fails to reply. A beneficiary containing "closed" is rejected.
 */
@RestController
@RequestMapping("/partner")
class PartnerBank {
    record Transfer(UUID reference, String message) {}

    private final JdbcClient db;
    private final Chaos chaos;

    PartnerBank(JdbcClient db, Chaos chaos) {
        this.db = db;
        this.chaos = chaos;
    }

    @PostMapping("/transfers")
    ResponseEntity<Map<String, String>> submit(@RequestBody Transfer t) {
        if (chaos.partner == Chaos.Partner.DOWN) return unavailable();
        String status = t.message().toLowerCase().contains("closed") ? "REJECTED" : "ACCEPTED";
        // The same reference is only ever processed once, so resending is safe.
        db.sql("INSERT INTO partner_transfers (reference, status, message) VALUES (?, ?, ?) ON CONFLICT DO NOTHING")
                .params(t.reference(), status, t.message()).update();
        if (chaos.partner == Chaos.Partner.FLAKY && ThreadLocalRandom.current().nextInt(10) < 6) return unavailable();
        return status(t.reference());
    }

    @GetMapping("/transfers/{reference}")
    ResponseEntity<Map<String, String>> status(@PathVariable UUID reference) {
        if (chaos.partner == Chaos.Partner.DOWN) return unavailable();
        String status = db.sql("SELECT status FROM partner_transfers WHERE reference = ?").param(reference)
                .query(String.class).optional().orElse("NOT_FOUND");
        return ResponseEntity.ok(Map.of("status", status));
    }

    private static ResponseEntity<Map<String, String>> unavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
    }
}
