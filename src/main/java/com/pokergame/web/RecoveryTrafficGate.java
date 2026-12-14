package com.pokergame.web;

import com.pokergame.persistence.RecoveryStatus;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Answers 503 to every request except the health check until startup recovery has finished, so nobody sees a room
 * as missing only because it has not been loaded yet. With persistence off, recovery finishes at once.
 */
public class RecoveryTrafficGate extends OncePerRequestFilter {
    private static final String HEALTH_PATH_PREFIX = "/actuator/health";

    private final RecoveryStatus recovery;

    public RecoveryTrafficGate(RecoveryStatus recovery) {
        this.recovery = recovery;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        if (!recovery.isRecoveryFinished() && !request.getRequestURI().startsWith(HEALTH_PATH_PREFIX)) {
            response.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE, "Recovery is not complete");
            return;
        }
        filterChain.doFilter(request, response);
    }
}
