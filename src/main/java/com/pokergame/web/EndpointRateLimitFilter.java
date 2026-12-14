package com.pokergame.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

/**
 * Answers 429 once a client IP has used up its allowance for {@code POST /api/room/create} or
 * {@code /api/room/join}. CORS preflights are not counted.
 */
@Component
public class EndpointRateLimitFilter extends OncePerRequestFilter {
    private static final Logger logger = LoggerFactory.getLogger(EndpointRateLimitFilter.class);

    private final RateLimitService rateLimitService;
    private final ObjectMapper objectMapper;
    private final boolean trustProxy;

    private final LogThrottler logThrottler = new LogThrottler(5000L);

    /** @param trustProxy whether the client IP comes from {@code X-Forwarded-For} */
    public EndpointRateLimitFilter(
            RateLimitService rateLimitService,
            ObjectMapper objectMapper,
            @Value("${poker.security.trust-proxy:false}") boolean trustProxy) {
        this.rateLimitService = rateLimitService;
        this.objectMapper = objectMapper;
        this.trustProxy = trustProxy;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String path = request.getRequestURI();

        // CORS preflight (OPTIONS) requests are skipped: they carry no room action, and counting them would
        // halve a browser client's allowance because every real request is preceded by one.
        boolean preflight = HttpMethod.OPTIONS.matches(request.getMethod());
        if (!preflight && (path.equals("/api/room/create") || path.equals("/api/room/join"))) {
            String clientIp = SecurityUtils.getClientIp(request, trustProxy);
            // Key by IP + Path to prevent IP-based flooding across different actions
            String key = clientIp + ":" + path;

            RateLimitService.Decision decision = rateLimitService.consumeRest(key);
            if (!decision.allowed()) {
                if (logThrottler.shouldLog(key)) {
                    logger.warn("Rate limit exceeded (429): method={}, path={}, clientIp={}, limit={} req/{}",
                            request.getMethod(), path, clientIp, RateLimitService.REST_CAPACITY,
                            RateLimitService.REST_WINDOW);
                }
                response.setHeader("Retry-After", Long.toString(decision.retryAfterSeconds()));
                ProblemResponses.writeProblem(response, objectMapper, HttpStatus.TOO_MANY_REQUESTS,
                        RateLimitService.tooManyRequestsMessage(decision.retryAfterSeconds()));
                return;
            }
        }

        filterChain.doFilter(request, response);
    }
}
