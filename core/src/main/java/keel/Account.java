package keel;

import java.time.Instant;

public record Account(long id, String name, String ownerClient, String kind, long balance, long reserved,
                      Instant createdAt) {
    public long available() {
        return balance - reserved;
    }
}
