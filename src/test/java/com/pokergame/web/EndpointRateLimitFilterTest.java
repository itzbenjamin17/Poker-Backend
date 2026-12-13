package com.pokergame.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.pokergame.testutil.MutableClock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.ObjectMapper;

/** Unit tests for {@link EndpointRateLimitFilter}, with a real {@link RateLimitService}. */
@Tag("unit")
@DisplayName("EndpointRateLimitFilter")
class EndpointRateLimitFilterTest {

    private final RateLimitService rateLimitService = new RateLimitService(true, new MutableClock(1_700_000_000_000L));
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("should use remote address when trustProxy is false")
    void givenTrustProxyFalse_whenDoFilter_thenUseRemoteAddress() throws Exception {
        EndpointRateLimitFilter filter = new EndpointRateLimitFilter(rateLimitService, objectMapper, false);
        for (int i = 0; i < RateLimitService.REST_CAPACITY; i++) {
            assertThat(send(filter, "POST", "/api/room/create", "192.168.1.100", "203.0.113." + i).getStatus())
                    .isEqualTo(200);
        }

        // A new forwarded address does not help: the key is the remote address.
        MockHttpServletResponse limited = send(filter, "POST", "/api/room/create", "192.168.1.100", "198.51.100.1");
        MockHttpServletResponse otherClient = send(filter, "POST", "/api/room/create", "192.168.1.101", null);

        assertThat(limited.getStatus()).isEqualTo(429);
        assertThat(otherClient.getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("should extract first IP from X-Forwarded-For when trustProxy is true")
    void givenTrustProxyTrue_whenDoFilter_thenExtractForwardedIp() throws Exception {
        EndpointRateLimitFilter filter = new EndpointRateLimitFilter(rateLimitService, objectMapper, true);
        for (int i = 0; i < RateLimitService.REST_CAPACITY; i++) {
            assertThat(send(filter, "POST", "/api/room/join", "10.0.0." + i, "203.0.113.195, 198.51.100.17")
                    .getStatus()).isEqualTo(200);
        }

        MockHttpServletResponse limited = send(filter, "POST", "/api/room/join", "10.0.0.99", "203.0.113.195");
        MockHttpServletResponse otherClient = send(filter, "POST", "/api/room/join", "10.0.0.1", "203.0.113.196");

        assertThat(limited.getStatus()).isEqualTo(429);
        assertThat(otherClient.getStatus()).isEqualTo(200);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/room/create", "/api/room/join"})
    @DisplayName("should reject with HTTP 429 ProblemDetail and Retry-After header when rate limit is exceeded")
    void givenRateLimitExceeded_whenDoFilter_thenReturns429ProblemDetail(String path) throws Exception {
        EndpointRateLimitFilter filter = new EndpointRateLimitFilter(rateLimitService, objectMapper, false);
        for (int i = 0; i < RateLimitService.REST_CAPACITY; i++) {
            send(filter, "POST", path, "10.1.1.1", null);
        }
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setRemoteAddr("10.1.1.1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = new MockFilterChain();

        filter.doFilterInternal(request, response, filterChain);

        // 20 requests a minute refill one every 3 seconds.
        assertThat(response.getStatus()).isEqualTo(429);
        assertThat(response.getHeader("Retry-After")).isEqualTo("3");
        assertThat(response.getContentType()).contains("application/problem+json");
        assertThat(response.getContentAsString())
                .contains("\"status\":429")
                .contains("\"title\":\"Too Many Requests\"")
                .contains("\"detail\":\"Too many requests. Please try again in 3 seconds.\"");
        assertThat(filterChain.getRequest()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/room/create", "/api/room/join"})
    @DisplayName("should pass CORS preflight requests through without consuming rate limit tokens")
    void givenCorsPreflight_whenDoFilter_thenPassThroughWithoutRateLimiting(String path) throws Exception {
        EndpointRateLimitFilter filter = new EndpointRateLimitFilter(rateLimitService, objectMapper, false);

        for (int i = 0; i <= RateLimitService.REST_CAPACITY; i++) {
            assertThat(send(filter, "OPTIONS", path, "10.1.1.2", null).getStatus()).isEqualTo(200);
        }

        assertThat(rateLimitService.getRestBucketCount()).isZero();
        assertThat(send(filter, "POST", path, "10.1.1.2", null).getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("should permit other endpoints without consuming rate limit tokens")
    void givenUnrestrictedEndpoint_whenDoFilter_thenPassThroughWithoutRateLimiting() throws Exception {
        EndpointRateLimitFilter filter = new EndpointRateLimitFilter(rateLimitService, objectMapper, false);

        for (int i = 0; i <= RateLimitService.REST_CAPACITY; i++) {
            assertThat(send(filter, "GET", "/actuator/health", "10.1.1.3", null).getStatus()).isEqualTo(200);
        }

        assertThat(rateLimitService.getRestBucketCount()).isZero();
    }

    private static MockHttpServletResponse send(EndpointRateLimitFilter filter, String method, String path,
            String remoteAddr, String forwardedFor) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRemoteAddr(remoteAddr);
        if (forwardedFor != null) {
            request.addHeader("X-Forwarded-For", forwardedFor);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilterInternal(request, response, new MockFilterChain());
        return response;
    }
}
