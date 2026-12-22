package keel;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The fraud signals. Live scoring and the training data both call this one function, so the model
 * cannot be trained on one definition and served another.
 */
public final class Features {
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    /** A past payment, seen from one side: the other account, the amount and the time. */
    public record Past(long other, long amount, Instant at) {}

    /**
     * @param sent        the sender's completed payments in the last 30 days
     * @param attempts    the sender's payments of any outcome in the last hour
     * @param payeeIn     money the payee received in the last 24 hours
     * @param payeeOut    money the payee sent in the last 24 hours
     * @param paidBefore  true only if an earlier payment to this payee actually completed
     */
    public record Context(long sender, long amount, long available, Instant at, Instant payeeOpened,
                          List<Past> sent, int attempts, List<Past> payeeIn, List<Past> payeeOut,
                          boolean paidBefore) {}

    public static Map<String, Double> of(Context c) {
        double usual = c.sent().stream().mapToLong(Past::amount).average().orElse(0);
        long received = c.payeeIn().stream().mapToLong(Past::amount).sum();
        long forwarded = c.payeeOut().stream().mapToLong(Past::amount).sum();

        Map<String, Double> f = new LinkedHashMap<>();
        f.put("amount", Math.log10(c.amount()));
        f.put("above_usual", usual > 0 ? Math.log10(c.amount() / usual) : 0.0);
        f.put("drains_account", c.available() > 0 ? Math.min((double) c.amount() / c.available(), 1.0) : 1.0);
        f.put("new_payee", c.paidBefore() ? 0.0 : 1.0);
        f.put("burst", Math.log1p(c.attempts()));
        f.put("night", c.at().atZone(INDIA).getHour() < 5 ? 1.0 : 0.0);
        f.put("payee_fan_in", Math.log1p(c.payeeIn().stream().mapToLong(Past::other)
                .filter(o -> o != c.sender()).distinct().count()));
        f.put("payee_pass_through", received > 0 ? Math.min((double) forwarded / received, 1.0) : 0.0);
        f.put("young_payee", Duration.between(c.payeeOpened(), c.at()).toDays() < 7 ? 1.0 : 0.0);
        return f;
    }

    private Features() {}
}
