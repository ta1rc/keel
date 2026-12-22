package keel;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record Payment(UUID id, long fromAccount, long toAccount, long amount, String description, String beneficiary,
                      String state, Double riskScore, String model, Double shadowScore, String shadowModel,
                      Boolean shadowFlag, List<Reason> reasons, String createdBy, Instant createdAt,
                      String decidedBy, int attempts) {

    public record Reason(String feature, String why, double weight) {}

    /** A customer learns that a payment is held, never why: the reasons would teach a thief what to avoid. */
    public Payment forCustomer() {
        return new Payment(id, fromAccount, toAccount, amount, description, beneficiary, state, null, null, null,
                null, null, List.of(), createdBy, createdAt, null, attempts);
    }
}
