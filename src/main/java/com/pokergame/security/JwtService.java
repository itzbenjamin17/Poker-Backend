package com.pokergame.security;

import static java.util.Objects.requireNonNull;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import java.time.Clock;
import java.util.Date;
import java.util.Optional;
import javax.crypto.SecretKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Service responsible for generating and validating JWT tokens for stateless
 * authentication.
 * No user accounts are required; the token's subject is the player's name.
 */
@Service
public class JwtService {
    private static final Logger logger = LoggerFactory.getLogger(JwtService.class);

    private final SecretKey secretKey;
    private final long expirationMillis;
    private final Clock clock;

    /**
     * Creates the JWT service and decodes the configured Base64 HMAC signing key.
     *
     * @param secretKeyString  Base64-encoded HMAC secret (at least 512 bits)
     * @param expirationMillis token validity duration in milliseconds
     * @param clock            clock used for token issuance and expiry validation
     * @throws IllegalStateException if the key is absent, malformed, or too weak
     */
    public JwtService(
            @Value("${app.jwt.base64-secret}") String secretKeyString,
            @Value("${jwt.expirationMillis:14400000}") long expirationMillis,
            Clock clock) {
        this.clock = requireNonNull(clock, "clock must not be null");
        this.expirationMillis = expirationMillis;
        if (secretKeyString == null || secretKeyString.isBlank()) {
            throw new IllegalStateException(
                    "JWT base64 secret key is missing. Please provide it via 'app.jwt.base64-secret' or the JWT_SECRET environment variable.");
        }
        try {
            byte[] keyBytes = Decoders.BASE64.decode(secretKeyString);
            this.secretKey = Keys.hmacShaKeyFor(keyBytes);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "JWT secret key parsing failed. Ensure it is a valid Base64 string and provides at least 512 bits of key material.",
                    e);
        }
    }

    /**
     * Generates a signed JWT for the given player, room, and membership ID.
     *
     * @param playerName player identity stored as the token subject
     * @param roomId room identity stored as a required claim
     * @param membershipId unique membership identity stored as a claim
     * @return signed token with the configured expiry
     */
    public String generateToken(String playerName, String roomId, String membershipId) {
        long now = clock.millis();
        var builder = Jwts.builder()
                .subject(playerName)
                .claim("roomId", roomId)
                .issuedAt(new Date(now))
                .expiration(new Date(now + expirationMillis));

        if (membershipId != null && !membershipId.isBlank()) {
            builder.claim("membershipId", membershipId);
        }

        return builder.signWith(secretKey).compact();
    }

    /**
     * Validates a JWT's signature, expiry, and required claims and builds the principal in a single pass.
     *
     * @param token encoded JWT to validate and parse
     * @return populated {@link PlayerPrincipal} when valid, or empty when missing, untrusted, expired, or incomplete
     */
    public Optional<PlayerPrincipal> parseValidPrincipal(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        try {
            Claims claims = parseClaims(token);
            String subject = claims.getSubject();
            String roomId = claims.get("roomId", String.class);
            String membershipId = resolveMembershipId(claims);
            if (subject == null || subject.isBlank()
                    || roomId == null || roomId.isBlank()
                    || membershipId == null || membershipId.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(new PlayerPrincipal(subject, roomId, membershipId));
        } catch (Exception e) {
            logger.debug("JWT validation failed: {}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private Claims parseClaims(String token) {
        return Jwts.parser()
                .verifyWith(secretKey)
                .clock(() -> Date.from(clock.instant()))
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    // Reads the current membership claim, accepting the legacy "mid" claim when present.
    private static String resolveMembershipId(Claims claims) {
        String membershipId = claims.get("membershipId", String.class);
        if (membershipId == null) {
            membershipId = claims.get("mid", String.class);
        }
        return membershipId;
    }
}
