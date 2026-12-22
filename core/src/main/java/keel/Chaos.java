package keel;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Faults that the demo page can switch on. Everything is off unless someone turns it on. */
@Component
public class Chaos {
    public enum Partner { HEALTHY, FLAKY, DOWN }

    volatile boolean fraudDown;
    volatile boolean relayDown;
    volatile Partner partner = Partner.HEALTHY;

    @Value("${keel.public:false}")
    private boolean open;
    volatile long changedAt;

    /** On a shared demo, one visitor's outage must not stay switched on for the next. */
    @Scheduled(fixedDelay = 10_000)
    void expire() {
        if (open && System.currentTimeMillis() - changedAt > 90_000) reset();
    }

    void reset() {
        fraudDown = false;
        relayDown = false;
        partner = Partner.HEALTHY;
    }
}
