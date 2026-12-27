package com.taskflow.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.taskflow.config.ProxyProperties;
import com.taskflow.config.RateLimitProperties;

import tools.jackson.databind.json.JsonMapper;

class RateLimitFilterTest {

    private final JsonMapper objectMapper = JsonMapper.builder().build();

    @Test
    void rejectsLoginAfterThePerMinuteLimitIsExhausted() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(properties(10), proxyProperties(), objectMapper);

        for (int attempt = 0; attempt < 10; attempt++) {
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(loginRequest("203.0.113.7"), response, (request, result) -> { });
            assertThat(response.getStatus()).isEqualTo(200);
        }

        MockHttpServletResponse blocked = new MockHttpServletResponse();
        filter.doFilter(loginRequest("203.0.113.7"), blocked, (request, result) -> { });

        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(blocked.getHeader("Retry-After")).isNotBlank();
        assertThat(blocked.getHeader("X-RateLimit-Remaining")).isEqualTo("0");
        assertThat(blocked.getContentType()).contains("application/json");
        assertThat(blocked.getContentAsString()).contains("RATE_LIMIT_EXCEEDED");
    }

    @Test
    void tracksEachClientIpIndependently() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(properties(1), proxyProperties(), objectMapper);

        MockHttpServletResponse first = new MockHttpServletResponse();
        filter.doFilter(loginRequest("198.51.100.1"), first, (request, result) -> { });
        assertThat(first.getStatus()).isEqualTo(200);

        MockHttpServletResponse sameClient = new MockHttpServletResponse();
        filter.doFilter(loginRequest("198.51.100.1"), sameClient, (request, result) -> { });
        assertThat(sameClient.getStatus()).isEqualTo(429);

        MockHttpServletResponse otherClient = new MockHttpServletResponse();
        filter.doFilter(loginRequest("198.51.100.2"), otherClient, (request, result) -> { });
        assertThat(otherClient.getStatus()).isEqualTo(200);
    }

    @Test
    void boundsTrackedClientBucketsAndUsesAnOverflowBucket() throws Exception {
        RateLimitProperties limitedProperties = new RateLimitProperties(
                true,
                120,
                1,
                3,
                5,
                true,
                2
        );
        RateLimitFilter filter = new RateLimitFilter(limitedProperties, proxyProperties(), objectMapper);

        MockHttpServletResponse firstClient = new MockHttpServletResponse();
        filter.doFilter(loginRequest("198.51.100.1"), firstClient, (request, result) -> { });
        assertThat(firstClient.getStatus()).isEqualTo(200);

        MockHttpServletResponse secondClient = new MockHttpServletResponse();
        filter.doFilter(loginRequest("198.51.100.2"), secondClient, (request, result) -> { });
        assertThat(secondClient.getStatus()).isEqualTo(200);

        MockHttpServletResponse firstOverflowClient = new MockHttpServletResponse();
        filter.doFilter(loginRequest("198.51.100.3"), firstOverflowClient, (request, result) -> { });
        assertThat(firstOverflowClient.getStatus()).isEqualTo(200);

        MockHttpServletResponse secondOverflowClient = new MockHttpServletResponse();
        filter.doFilter(loginRequest("198.51.100.4"), secondOverflowClient, (request, result) -> { });
        assertThat(secondOverflowClient.getStatus()).isEqualTo(429);
    }

    @Test
    void leavesNonApiTrafficAndPreflightRequestsAlone() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(properties(1), proxyProperties(), objectMapper);

        MockHttpServletResponse page = new MockHttpServletResponse();
        filter.doFilter(request("GET", "/index.html", "198.51.100.9"), page, (req, res) -> { });
        assertThat(page.getStatus()).isEqualTo(200);

        for (int attempt = 0; attempt < 5; attempt++) {
            MockHttpServletResponse preflight = new MockHttpServletResponse();
            filter.doFilter(request("OPTIONS", "/api/auth/login", "198.51.100.9"), preflight, (req, res) -> { });
            assertThat(preflight.getStatus()).isEqualTo(200);
        }
    }

    @Test
    void productionProxySecretRejectsDirectApiRequestsButAllowsHealthAndPreflight() throws Exception {
        ProxyProperties protectedProxy = new ProxyProperties("long-test-secret", true);
        RateLimitFilter filter = new RateLimitFilter(properties(10), protectedProxy, objectMapper);

        MockHttpServletResponse directApi = new MockHttpServletResponse();
        filter.doFilter(loginRequest("203.0.113.7"), directApi, (request, result) -> { });
        assertThat(directApi.getStatus()).isEqualTo(403);
        assertThat(directApi.getContentAsString()).contains("ORIGIN_NOT_ALLOWED");

        MockHttpServletRequest proxyRequest = loginRequest("203.0.113.7");
        proxyRequest.addHeader("X-TaskFlow-Origin-Secret", "long-test-secret");
        MockHttpServletResponse forwardedApi = new MockHttpServletResponse();
        filter.doFilter(proxyRequest, forwardedApi, (request, result) -> { });
        assertThat(forwardedApi.getStatus()).isEqualTo(200);

        MockHttpServletResponse health = new MockHttpServletResponse();
        filter.doFilter(request("GET", "/api/health", "203.0.113.7"), health, (request, result) -> { });
        assertThat(health.getStatus()).isEqualTo(200);

        MockHttpServletResponse preflight = new MockHttpServletResponse();
        filter.doFilter(request("OPTIONS", "/api/auth/login", "203.0.113.7"), preflight, (request, result) -> { });
        assertThat(preflight.getStatus()).isEqualTo(200);
    }

    @Test
    void doesNotRateLimitHealthChecks() throws Exception {
        RateLimitProperties strictGlobalLimit = new RateLimitProperties(
                true,
                1,
                1,
                1,
                1,
                true,
                20_000
        );
        RateLimitFilter filter = new RateLimitFilter(strictGlobalLimit, proxyProperties(), objectMapper);

        for (int attempt = 0; attempt < 3; attempt++) {
            MockHttpServletResponse health = new MockHttpServletResponse();
            filter.doFilter(request("GET", "/api/health", "203.0.113.7"), health, (req, res) -> { });
            assertThat(health.getStatus()).isEqualTo(200);
        }
    }

    private RateLimitProperties properties(int loginPerMinute) {
        return new RateLimitProperties(true, 120, loginPerMinute, 3, 5, true, 20_000);
    }

    private ProxyProperties proxyProperties() {
        return new ProxyProperties("", false);
    }

    private MockHttpServletRequest loginRequest(String clientIp) {
        return request("POST", "/api/auth/login", clientIp);
    }

    private MockHttpServletRequest request(String method, String path, String clientIp) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRequestURI(path);
        request.addHeader("X-Forwarded-For", clientIp);
        return request;
    }
}
