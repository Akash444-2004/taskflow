package com.taskflow.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import tools.jackson.databind.ObjectMapper;
import com.taskflow.config.ProxyProperties;
import com.taskflow.config.RateLimitProperties;
import com.taskflow.exception.ApiErrorResponse;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Per-client-IP token-bucket rate limiting.
 *
 * <p>Runs before the Spring Security chain so unauthenticated floods on
 * protected endpoints are rejected early. Limits are configured under
 * {@code app.rate-limit.*}. Buckets live in memory: this design targets the
 * single API instance used by the Render deployment. A horizontally scaled
 * deployment should move the bucket store to Redis.
 *
 * <p>When {@code trust-forwarded-for} is enabled the first {@code X-Forwarded-For}
 * hop is used. Production requests must pass the shared-secret proxy check before
 * this header is trusted; Vercel overwrites the header with the visitor IP.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

    private static final long IDLE_EVICTION_NANOS = Duration.ofMinutes(10).toNanos();
    private static final long EVICTION_INTERVAL_NANOS = Duration.ofMinutes(1).toNanos();
    private static final String ORIGIN_SECRET_HEADER = "X-TaskFlow-Origin-Secret";
    private static final String HEALTH_PATH = "/api/health";

    private final RateLimitProperties properties;
    private final ProxyProperties proxyProperties;
    private final ObjectMapper objectMapper;
    private final ConcurrentHashMap<String, ClientBucket> buckets = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Bucket> overflowBuckets = new ConcurrentHashMap<>();
    private long nextEvictionCheckNanos;

    public RateLimitFilter(
            RateLimitProperties properties,
            ProxyProperties proxyProperties,
            ObjectMapper objectMapper
    ) {
        this.properties = properties;
        this.proxyProperties = proxyProperties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String path = request.getRequestURI();

        if (!path.startsWith("/api/")) {
            filterChain.doFilter(request, response);
            return;
        }

        if (proxyProperties.requireSharedSecret()
                && !HEALTH_PATH.equals(path)
                && !HttpMethod.OPTIONS.matches(request.getMethod())
                && !hasValidOriginSecret(request.getHeader(ORIGIN_SECRET_HEADER))) {
            response.setStatus(HttpStatus.FORBIDDEN.value());
            response.setContentType("application/json");
            response.setCharacterEncoding("UTF-8");
            objectMapper.writeValue(response.getOutputStream(), ApiErrorResponse.of(
                    HttpStatus.FORBIDDEN,
                    "ORIGIN_NOT_ALLOWED",
                    "This API only accepts requests through the configured proxy.",
                    path
            ));
            return;
        }

        if (!properties.enabled()
                || HttpMethod.OPTIONS.matches(request.getMethod())
                || HEALTH_PATH.equals(path)) {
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

    private boolean hasValidOriginSecret(String providedSecret) {
        if (providedSecret == null) {
            return false;
        }
        return MessageDigest.isEqual(
                proxyProperties.sharedSecret().getBytes(StandardCharsets.UTF_8),
                providedSecret.getBytes(StandardCharsets.UTF_8)
        );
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
        long now = System.nanoTime();
        ClientBucket existing = buckets.get(key);
        if (existing != null) {
            existing.lastSeen.set(now);
            return existing.bucket;
        }

        return createBucket(key, rule, now);
    }

    private synchronized Bucket createBucket(String key, LimitRule rule, long now) {
        ClientBucket existing = buckets.get(key);
        if (existing != null) {
            existing.lastSeen.set(now);
            return existing.bucket;
        }

        if (buckets.size() >= properties.maxTrackedClients() && now >= nextEvictionCheckNanos) {
            nextEvictionCheckNanos = now + EVICTION_INTERVAL_NANOS;
            evictIdleClients(now);
        }

        if (buckets.size() >= properties.maxTrackedClients()) {
            return overflowBuckets.computeIfAbsent(rule.name(), ignored -> newBucket(rule));
        }

        ClientBucket created = new ClientBucket(newBucket(rule));
        created.lastSeen.set(now);
        buckets.put(key, created);
        return created.bucket;
    }

    private Bucket newBucket(LimitRule rule) {
        return Bucket.builder()
                .addLimit(Bandwidth.builder()
                        .capacity(rule.perMinute())
                        .refillGreedy(rule.perMinute(), Duration.ofMinutes(1))
                        .build())
                .build();
    }

    private void evictIdleClients(long now) {
        if (buckets.size() < properties.maxTrackedClients()) {
            return;
        }
        buckets.entrySet().removeIf(entry -> now - entry.getValue().lastSeen.get() > IDLE_EVICTION_NANOS);
    }

    private String clientIp(HttpServletRequest request) {
        if (properties.trustForwardedFor()) {
            String forwardedFor = request.getHeader("X-Forwarded-For");
            if (forwardedFor != null && !forwardedFor.isBlank()) {
                int comma = forwardedFor.indexOf(',');
                return (comma > 0 ? forwardedFor.substring(0, comma) : forwardedFor).trim();
            }
        }
        return request.getRemoteAddr();
    }

    private record LimitRule(String name, int perMinute) {
    }

    private static final class ClientBucket {

        private final Bucket bucket;
        private final AtomicLong lastSeen = new AtomicLong(System.nanoTime());

        private ClientBucket(Bucket bucket) {
            this.bucket = bucket;
        }
    }
}
