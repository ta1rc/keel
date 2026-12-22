package keel;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Calls the fraud service. If it is slow or down, simple rules take over: payments keep flowing,
 * risky looking ones are held, and after three failures the service is left alone for ten seconds.
 */
@Component
public class FraudClient {
    public record Scored(String model, double score, double threshold, List<Payment.Reason> reasons) {
        boolean flagged() {
            return score >= threshold;
        }
    }

    public record Verdict(Scored champion, Scored challenger) {}

    private final RestClient http;
    private final Chaos chaos;
    private int failures;
    private long openUntil;

    FraudClient(@Value("${keel.fraud-url}") String url, Chaos chaos) {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofMillis(300)).build());
        factory.setReadTimeout(Duration.ofMillis(800));
        this.http = RestClient.builder().baseUrl(url).requestFactory(factory).build();
        this.chaos = chaos;
    }

    Verdict score(Map<String, Double> features, String champion, String challenger) {
        if (!chaos.fraudDown && System.currentTimeMillis() >= openUntil) {
            try {
                Verdict v = http.post().uri("/score")
                        .body(Map.of("features", features, "champion", champion, "challenger", challenger))
                        .retrieve().body(Verdict.class);
                failures = 0;
                return v;
            } catch (RuntimeException e) {
                if (++failures >= 3) openUntil = System.currentTimeMillis() + 10_000;
            }
        }
        return rules(features);
    }

    static Verdict rules(Map<String, Double> f) {
        boolean large = f.get("amount") >= Math.log10(5_000_000);
        boolean drain = f.get("new_payee") == 1.0 && f.get("drains_account") > 0.8;
        var reasons = new java.util.ArrayList<Payment.Reason>();
        if (large) reasons.add(new Payment.Reason("amount", "over ₹50,000 while the model is unavailable", 1));
        if (drain) reasons.add(new Payment.Reason("drains_account", "empties the account to a new payee", 1));
        return new Verdict(new Scored("fallback-rules", large || drain ? 1.0 : 0.0, 0.5, reasons), null);
    }
}
