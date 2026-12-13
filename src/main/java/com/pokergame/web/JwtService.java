package com.pokergame.web;

import static java.util.Objects.requireNonNull;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtParser;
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
 * Issues and checks the signed tokens players hold. A token names the player ({@code sub}), the room ({@code roomId})
 * and the membership ({@code membershipId}); there are no user accounts.
 */
@Service
public class JwtService {
    private static final Logger logger = LoggerFactory.getLogger(JwtService.class);

    private final SecretKey secretKey;
    private final JwtParser parser;
    private final long expirationMillis;
    private final Clock clock;

    /**
     * Creates the service and decodes the Base64 HMAC signing key.
     *
     * @param secretKeyString  Base64-encoded HMAC secret of at least 512 bits
     * @param expirationMillis how long a token stays valid
     * @throws IllegalStateException if the key is missing, malformed or too weak
     */
    public JwtService(
            @Value("${app.jwt.base64-secret}") String secretKeyString,
            @Value("${jwt.expirationMillis:14400000}") long expirationMillis,
            Clock clock) {
        this.clock = clock;
        this.expirationMillis = expirationMillis;
        if (secretKeyString == null || secretKeyString.isBlank()) {
            throw new IllegalStateException("JWT base64 secret key is missing. Please provide it via "
                    + "'app.jwt.base64-secret' or the JWT_SECRET environment variable.");
        }
        try {
            byte[] keyBytes = Decoders.BASE64.decode(secretKeyString);
            this.secretKey = Keys.hmacShaKeyFor(keyBytes);
        } catch (Exception e) {
            throw new IllegalStateException("JWT secret key parsing failed. Ensure it is a valid Base64 string and "
                    + "provides at least 512 bits of key material.", e);
        }
        this.parser = Jwts.parser()
                .verifyWith(secretKey)
                .clock(() -> Date.from(clock.instant()))
                .build();
    }

    /** Returns a signed token for this player's membership of this room, valid for the configured time. */
    public String generateToken(String playerName, String roomId, String membershipId) {
        requireNonNull(playerName, "playerName must not be null");
        requireNonNull(roomId, "roomId must not be null");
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
     * Checks a token's signature, expiry and claims.
     *
     * @return the player it names, or empty when it is missing, untrusted, expired or lacks a claim
     */
    public Optional<PlayerPrincipal> parseValidPrincipal(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        try {
            Claims claims = parseClaims(token);
            String subject = claims.getSubject();
            String roomId = claims.get("roomId", String.class);
            String membershipId = findMembershipId(claims);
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
        return parser.parseSignedClaims(token).getPayload();
    }

    // Reads the membership claim, accepting the legacy "mid" claim when present.
    private static String findMembershipId(Claims claims) {
        String membershipId = claims.get("membershipId", String.class);
        if (membershipId == null) {
            membershipId = claims.get("mid", String.class);
        }
        return membershipId;
    }
}
