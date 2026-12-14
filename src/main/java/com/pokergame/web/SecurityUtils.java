package com.pokergame.web;

import jakarta.servlet.http.HttpServletRequest;
import java.security.Principal;
import org.springframework.security.core.Authentication;

/** Reads the player behind a request and the client's IP address. */
public final class SecurityUtils {

    private SecurityUtils() {
        // utility class
    }

    /**
     * Returns the player a principal names, directly or inside an {@link Authentication}.
     *
     * @throws UnauthorisedActionException if the principal is missing or names no player
     */
    public static PlayerPrincipal getPlayer(Principal principal) {
        PlayerPrincipal playerPrincipal = getPlayerOrNull(principal);
        if (playerPrincipal != null) {
            return playerPrincipal;
        }
        throw new UnauthorisedActionException("Invalid authentication principal");
    }

    /** Returns the player a principal names, directly or inside an {@link Authentication}, or null. */
    public static PlayerPrincipal getPlayerOrNull(Principal principal) {
        return switch (principal) {
            case PlayerPrincipal playerPrincipal -> playerPrincipal;
            case Authentication authentication
                    when authentication.getPrincipal() instanceof PlayerPrincipal playerPrincipal -> playerPrincipal;
            case null, default -> null;
        };
    }

    /**
     * Returns the client's IP address: the first {@code X-Forwarded-For} entry when the proxy is trusted and sent
     * one, otherwise the connection's remote address.
     */
    public static String getClientIp(HttpServletRequest request, boolean trustProxy) {
        if (trustProxy) {
            String forwardedFor = request.getHeader("X-Forwarded-For");
            if (forwardedFor != null && !forwardedFor.isBlank()) {
                int commaIndex = forwardedFor.indexOf(',');
                String firstIp = (commaIndex >= 0 ? forwardedFor.substring(0, commaIndex) : forwardedFor).trim();
                if (!firstIp.isEmpty()) {
                    return firstIp;
                }
            }
        }
        return request.getRemoteAddr();
    }
}
