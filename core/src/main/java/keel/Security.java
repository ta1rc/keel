package keel;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
class Security {
    @Bean
    SecurityFilterChain chain(HttpSecurity http, Clients clients) throws Exception {
        var keys = new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                            FilterChain next) throws ServletException, IOException {
                String header = request.getHeader("Authorization");
                if (header != null && header.startsWith("Bearer "))
                    clients.find(header.substring(7)).ifPresent(caller -> SecurityContextHolder.getContext()
                            .setAuthentication(new UsernamePasswordAuthenticationToken(caller, null,
                                    List.of(new SimpleGrantedAuthority("ROLE_" + caller.role())))));
                next.doFilter(request, response);
            }
        };
        return http
                .csrf(c -> c.disable()) // no cookies: every request carries its own key
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(e -> e.authenticationEntryPoint((q, r, x) -> r.sendError(401)))
                .addFilterBefore(keys, UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/api/demo/session").permitAll()
                        .requestMatchers("/shots/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/payments").hasRole("CUSTOMER")
                        .requestMatchers("/api/payments/*/decision").hasRole("ANALYST")
                        .requestMatchers("/api/payments/*/recommendation").hasAnyRole("ANALYST", "INVESTIGATOR")
                        .requestMatchers("/api/review/**", "/api/graph").hasAnyRole("ANALYST", "ADMIN", "INVESTIGATOR")
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/models/**").hasAnyRole("ANALYST", "ADMIN")
                        .requestMatchers("/api/audit", "/api/overview").hasAnyRole("ANALYST", "ADMIN")
                        .requestMatchers("/api/demo/**").hasRole("ADMIN")
                        .requestMatchers("/api/**").authenticated()
                        // The partner simulator and metrics are for this machine; do not expose them publicly.
                        .anyRequest().permitAll())
                .build();
    }
}
