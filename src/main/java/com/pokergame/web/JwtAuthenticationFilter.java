package com.pokergame.web;

import com.pokergame.runtime.MdcUtils;
import com.pokergame.runtime.MdcUtils.MdcScope;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

/**
 * Authenticates a request that carries {@code Authorization: Bearer <token>} and answers 401 for a token that is not
 * valid. While the request runs, the log context names the token's room and player.
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {
    private static final Logger logger = LoggerFactory.getLogger(JwtAuthenticationFilter.class);

    private final JwtService jwtService;
    private final ObjectMapper objectMapper;

    public JwtAuthenticationFilter(JwtService jwtService, ObjectMapper objectMapper) {
        this.jwtService = jwtService;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String authHeader = request.getHeader("Authorization");
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            // Clears any room or player left on this thread, so an anonymous request is never labelled with one.
            try (MdcScope _ = MdcUtils.setContext(null, null, null)) {
                filterChain.doFilter(request, response);
            }
            return;
        }
        String token = authHeader.substring(7);
        PlayerPrincipal principal = jwtService.parseValidPrincipal(token).orElse(null);
        if (principal == null) {
            logger.warn("Rejecting request with invalid or expired JWT");
            ProblemResponses.writeProblem(response, objectMapper, HttpStatus.UNAUTHORIZED,
                    "Session expired or invalid token");
            return;
        }
        PreAuthenticatedAuthenticationToken authentication = new PreAuthenticatedAuthenticationToken(
                principal, token, Collections.emptyList());
        authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
        SecurityContextHolder.getContext().setAuthentication(authentication);
        try (MdcScope _ = MdcUtils.setContext(principal.roomId(), principal.playerName(), null)) {
            logger.debug("Authenticated the request");
            filterChain.doFilter(request, response);
        }
    }
}
