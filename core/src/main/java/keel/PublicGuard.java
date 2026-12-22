package keel;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.InetAddress;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * For a demo that strangers can reach (KEEL_PUBLIC=true). The demo keys are public by design, so this
 * closes what they must not open, and stops one visitor from swamping the others.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnProperty(name = "keel.public", havingValue = "true")
class PublicGuard extends OncePerRequestFilter {
    private static final int WRITES_PER_MINUTE = 40;
    private static final int WRITES_PER_MINUTE_EVERYONE = 200;

    private final ConcurrentHashMap<String, Integer> writes = new ConcurrentHashMap<>();
    private long minute;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        String forwarded = request.getHeader("X-Forwarded-For");
        // The app calls its own partner simulator directly; anything from outside arrives through a proxy.
        boolean internal = forwarded == null && InetAddress.getByName(request.getRemoteAddr()).isLoopbackAddress();
        boolean closed = path.startsWith("/api/admin")
                || (!internal && (path.startsWith("/partner") || path.startsWith("/actuator/prometheus")));
        if (closed) {
            response.sendError(403);
            return;
        }
        if (!internal && request.getMethod().equals("POST")) {
            // The last address in the list is the one our own proxy saw, so a visitor cannot forge it.
            String who = forwarded == null ? request.getRemoteAddr()
                    : forwarded.substring(forwarded.lastIndexOf(',') + 1).strip();
            if (over(who)) {
                response.setStatus(429);
                response.setContentType("application/json");
                response.getWriter().write("{\"message\":\"Too many requests. Try again in a minute.\"}");
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private synchronized boolean over(String who) {
        long now = System.currentTimeMillis() / 60_000;
        if (now != minute) {
            minute = now;
            writes.clear();
        }
        return writes.merge(who, 1, Integer::sum) > WRITES_PER_MINUTE
                || writes.merge("*", 1, Integer::sum) > WRITES_PER_MINUTE_EVERYONE;
    }
}
