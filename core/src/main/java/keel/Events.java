package keel;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Transactional outbox to Kafka. Delivery is at least once: a crash after sending and before marking
 * sends the event again, so the consumer ignores an id it has already stored.
 */
@Component
@ConditionalOnProperty(name = "keel.kafka", havingValue = "true")
class Events {
    static final String TOPIC = "keel.payments";

    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final KafkaTemplate<Object, Object> kafka;
    private final Chaos chaos;

    Events(JdbcClient db, TransactionTemplate tx, KafkaTemplate<Object, Object> kafka, Chaos chaos) {
        this.db = db;
        this.tx = tx;
        this.kafka = kafka;
        this.chaos = chaos;
    }

    @Scheduled(fixedDelay = 300)
    void relay() {
        if (chaos.relayDown) return;
        tx.executeWithoutResult(status -> {
            List<Map<String, Object>> rows = db.sql("SELECT id, payment_id, payload FROM outbox WHERE published_at "
                    + "IS NULL ORDER BY id LIMIT 200 FOR UPDATE SKIP LOCKED").query().listOfRows();
            var sends = rows.stream().map(row -> kafka.send(TOPIC, row.get("payment_id").toString(),
                    row.get("id") + "\n" + row.get("payload"))).toList();
            try {
                for (var send : sends) send.get(6, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException("Kafka unavailable; events stay queued", e);
            }
            for (var row : rows)
                db.sql("UPDATE outbox SET published_at = now() WHERE id = ?").param(row.get("id")).update();
        });
    }

    @KafkaListener(topics = TOPIC)
    void consume(String message, @Header(KafkaHeaders.RECEIVED_KEY) String paymentId) {
        String[] parts = message.split("\n", 2);
        db.sql("INSERT INTO activity (event_id, payload) VALUES (?, ?) ON CONFLICT DO NOTHING")
                .params(Long.parseLong(parts[0]), parts[1]).update();
    }
}
