package keel;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class Clients {
    private final JdbcClient db;
    private final SecureRandom random = new SecureRandom();

    private final boolean demo;
    private final String adminKey;

    Clients(JdbcClient db, @Value("${keel.demo}") boolean demo, @Value("${keel.admin-key:}") String adminKey) {
        this.demo = demo;
        this.adminKey = adminKey;
        this.db = db;
    }

    /** Makes the first administrator, and switches off the published demo keys outside demo mode. */
    @EventListener(ApplicationReadyEvent.class)
    void start() {
        if (!demo)
            db.sql("UPDATE clients SET key_hash = 'disabled:' || name WHERE key_hash IN (:hashes)")
                    .param("hashes", java.util.stream.Stream.of("demo-customer", "asha", "ravi", "demo-investigator")
                            .map(n -> hash("demo-key-" + n)).toList())
                    .update();
        if (!adminKey.isBlank()) register("admin", Caller.Role.ADMIN, adminKey);
    }

    /** Returns the key once; only its hash is stored. The key is random, so a fast hash is enough. */
    public String create(String name, Caller.Role role) {
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        String key = "keel_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        register(name, role, key);
        return key;
    }

    void register(String name, Caller.Role role, String key) {
        db.sql("INSERT INTO clients (name, key_hash, role) VALUES (?, ?, ?) "
                        + "ON CONFLICT (name) DO UPDATE SET key_hash = excluded.key_hash")
                .params(name, hash(key), role.name()).update();
    }

    Optional<Caller> find(String key) {
        return db.sql("SELECT name, role FROM clients WHERE key_hash = ?").param(hash(key))
                .query((r, n) -> new Caller(r.getString("name"), Caller.Role.valueOf(r.getString("role")))).optional();
    }

    private static String hash(String key) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
