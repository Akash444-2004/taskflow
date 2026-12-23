package com.taskflow.security;

import java.io.IOException;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import com.taskflow.config.RateLimitProperties;
import com.taskflow.exception.ApiErrorResponse;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.ObjectMapper;

/**
 * Per-client-IP token-bucket rate limiting.
 *
 * <p>Runs before the Spring Security chain so unauthenticated floods on
 * protected endpoints are rejected early. Limits are configured under
 * {@code app.rate-limit.*}. Buckets live in a size-bounded in-memory LRU map:
 * this design targets the single API instance used by the Render deployment. A
 * horizontally scaled deployment should move the bucket store to Redis.
 *
 * <p>When {@code trust-forwarded-for} is enabled the <strong>right-most</strong>
 * valid {@code X-Forwarded-For} entry is used. Trusted proxies append the peer
 * they observed, so the right-most entry cannot be spoofed by a client that
 * sends its own {@code X-Forwarded-For} header (the old left-most behaviour was
 * trivially bypassable). Disable it only if the service is reachable directly
 * without a trusted reverse proxy.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

    private static final int MAX_TRACKED_CLIENTS = 20_000;
    private static final Pattern IPV4 = Pattern.compile(
            "^(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)(?:\\.(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)){3}$"
    );
    private static final Pattern IPV6_LITERAL = Pattern.compile(
            "^[0-9a-fA-F:]+(?:%[0-9A-Za-z_.-]+)?$"
    );

    private final RateLimitProperties properties;
    private final ObjectMapper objectMapper;
    private final Map<String, Bucket> buckets = Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Bucket> eldest) {
                    return size() > MAX_TRACKED_CLIENTS;
                }
            }
    );

    public RateLimitFilter(RateLimitProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String path = request.getRequestURI();

        if (!properties.enabled()
                || HttpMethod.OPTIONS.matches(request.getMethod())
                || (!path.startsWith("/api/") && !"/mcp".equals(path))) {
            filterChain.doFilter(request, response);
            return;
        }

        LimitRule rule = ruleFor(path);
        String key = rule.name() + '|' + clientIp(request);
        Bucket bucket = bucketFor(key, rule);

        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        if (probe.isConsumed()) {
            response.setHeader("X-RateLimit-Remaining", Long.toString(probe.getRemainingTokens()));
            filterChain.doFilter(request, response);
            return;
        }

        long retryAfterSeconds = Math.max(
                1,
                TimeUnit.NANOSECONDS.toSeconds(probe.getNanosToWaitForRefill()) + 1
        );

        log.warn("Rate limit '{}' exceeded for client {} at {}", rule.name(), key, path);

        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Retry-After", Long.toString(retryAfterSeconds));
        response.setHeader("X-RateLimit-Remaining", "0");

        objectMapper.writeValue(response.getOutputStream(), ApiErrorResponse.of(
                HttpStatus.TOO_MANY_REQUESTS,
                "RATE_LIMIT_EXCEEDED",
                "Too many requests. Please retry in " + retryAfterSeconds + " seconds.",
                path
        ));
    }

    private LimitRule ruleFor(String path) {
        if ("/api/auth/login".equals(path)) {
            return new LimitRule("login", properties.loginPerMinute());
        }
        if ("/api/auth/register".equals(path)) {
            return new LimitRule("register", properties.registerPerMinute());
        }
        if ("/api/users/me/password".equals(path)) {
            return new LimitRule("password-change", properties.passwordChangePerMinute());
        }
        return new LimitRule("global", properties.globalPerMinute());
    }

    private Bucket bucketFor(String key, LimitRule rule) {
        synchronized (buckets) {
            Bucket existing = buckets.get(key);
            if (existing != null) {
                return existing;
            }
            Bucket created = Bucket.builder()
                    .addLimit(Bandwidth.builder()
                            .capacity(rule.perMinute())
                            .refillGreedy(rule.perMinute(), Duration.ofMinutes(1))
                            .build())
                    .build();
            buckets.put(key, created);
            return created;
        }
    }

    private String clientIp(HttpServletRequest request) {
        if (properties.trustForwardedFor()) {
            String forwardedFor = request.getHeader("X-Forwarded-For");
            if (forwardedFor != null && !forwardedFor.isBlank()) {
                String[] hops = forwardedFor.split(",");
                for (int i = hops.length - 1; i >= 0; i--) {
                    String parsed = validIp(hops[i]);
                    if (parsed != null) {
                        return parsed;
                    }
                }
            }
        }
        String remote = validIp(request.getRemoteAddr());
        return remote != null ? remote : String.valueOf(request.getRemoteAddr());
    }

    private static String validIp(String candidate) {
        if (candidate == null) {
            return null;
        }
        String value = candidate.trim();
        if (value.isEmpty()) {
            return null;
        }
        if (IPV4.matcher(value).matches()) {
            return value;
        }
        // Keep IPv6 literals only; hostnames are never accepted from headers.
        if (value.contains(":") && IPV6_LITERAL.matcher(value).matches()) {
            return value.toLowerCase(Locale.ROOT);
        }
        return null;
    }

    private record LimitRule(String name, int perMinute) {
    }
}
