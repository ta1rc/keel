package keel;

import java.util.ArrayList;
import java.util.List;

/**
 * An optional record of what one payment actually did, for the "Under the hood" page. Outside a traced
 * call, {@link #step} does nothing.
 */
final class Trace {
    record Step(String system, String title, String detail, double ms) {}

    static final ScopedValue<Trace> CURRENT = ScopedValue.newInstance();

    final List<Step> steps = new ArrayList<>();
    private long last = System.nanoTime();

    static void step(String system, String title, String detail) {
        if (!CURRENT.isBound()) return;
        Trace t = CURRENT.get();
        long now = System.nanoTime();
        t.steps.add(new Step(system, title, detail, (now - t.last) / 1e6));
        t.last = now;
    }
}
