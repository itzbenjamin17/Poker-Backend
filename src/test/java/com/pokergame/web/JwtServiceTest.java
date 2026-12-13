package com.pokergame.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pokergame.testutil.MutableClock;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.stream.Stream;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** Unit tests for {@link JwtService}. */
@Tag("unit")
@DisplayName("JWT service")
class JwtServiceTest {

    private static final String TEST_SECRET =
            "Y2VudHVyeS1vbGQtc2VjcmV0LWtleS10aGF0LWlzLWRlZmluaXRlbHktbG9uZy1lbm91Z2gtZm9yLWhtYWMtc2hhLTUxMg==";
    private static final SecretKey TEST_SIGNING_KEY = Keys.hmacShaKeyFor(Decoders.BASE64.decode(TEST_SECRET));
    private static final long DEFAULT_EXPIRATION_MILLIS = 3_600_000L;
    private static final long INITIAL_EPOCH_MS = 1_700_000_000_000L;
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.ofEpochMilli(INITIAL_EPOCH_MS), ZoneOffset.UTC);
    private static final String TEST_ROOM = "test-room";
    private static final String TEST_MEMBERSHIP_ID = "mem-1";

    private final JwtService jwtService = new JwtService(TEST_SECRET, DEFAULT_EXPIRATION_MILLIS, FIXED_CLOCK);

    @Nested
    @DisplayName("token generation")
    class TokenGeneration {

        @Test
        @DisplayName("should generate a non-empty valid token for a valid player name")
        void givenValidPlayerName_whenGenerateToken_thenReturnSignedToken() {
            String token = jwtService.generateToken("TestPlayer", TEST_ROOM, TEST_MEMBERSHIP_ID);

            assertThat(token).isNotBlank();
            assertThat(jwtService.parseValidPrincipal(token))
                    .contains(new PlayerPrincipal("TestPlayer", TEST_ROOM, TEST_MEMBERSHIP_ID));
        }

        @Test
        @DisplayName("should generate different tokens for different players")
        void givenDifferentPlayers_whenGenerateToken_thenReturnDifferentTokens() {
            String firstToken = jwtService.generateToken("Player1", TEST_ROOM, TEST_MEMBERSHIP_ID);
            String secondToken = jwtService.generateToken("Player2", TEST_ROOM, TEST_MEMBERSHIP_ID);

            assertThat(firstToken).isNotEqualTo(secondToken);
        }

        @ParameterizedTest(name = "should preserve player name \"{0}\"")
        @MethodSource("com.pokergame.web.JwtServiceTest#specialPlayerNames")
        void givenSpecialOrLongPlayerNames_whenGenerateToken_thenPlayerNameCanBeExtracted(String playerName) {
            String token = jwtService.generateToken(playerName, TEST_ROOM, TEST_MEMBERSHIP_ID);

            assertThat(jwtService.parseValidPrincipal(token))
                    .isPresent()
                    .get()
                    .extracting(PlayerPrincipal::playerName)
                    .isEqualTo(playerName);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   "})
        @DisplayName("should reject a token with missing or blank subject even when roomId and membershipId are valid")
        void givenMissingOrBlankSubject_whenValidateAndExtract_thenReject(String subject) {
            String token = Jwts.builder()
                    .subject(subject)
                    .claim("roomId", TEST_ROOM)
                    .claim("membershipId", "mem-1")
                    .signWith(TEST_SIGNING_KEY)
                    .compact();

            assertThat(jwtService.parseValidPrincipal(token)).isEmpty();
        }

        @Test
        @DisplayName("should reject a token with missing roomId claim")
        void givenMissingRoomId_whenValidate_thenReturnEmpty() {
            String token = Jwts.builder()
                    .subject("TestPlayer")
                    .claim("membershipId", "mem-1")
                    .signWith(TEST_SIGNING_KEY)
                    .compact();

            assertThat(jwtService.parseValidPrincipal(token)).isEmpty();
        }

        @Test
        @DisplayName("should reject a token with blank roomId claim")
        void givenBlankRoomId_whenValidate_thenReturnEmpty() {
            String token = Jwts.builder()
                    .subject("TestPlayer")
                    .claim("roomId", "   ")
                    .claim("membershipId", "mem-1")
                    .signWith(TEST_SIGNING_KEY)
                    .compact();

            assertThat(jwtService.parseValidPrincipal(token)).isEmpty();
        }

        @Test
        @DisplayName("should include membershipId claim when provided in token generation")
        void givenMembershipId_whenGenerateToken_thenTokenIncludesMembershipIdClaim() {
            String membershipId = "mem-session-12345";
            String token = jwtService.generateToken("TestPlayer", TEST_ROOM, membershipId);

            assertThat(token).isNotBlank();
            assertThat(jwtService.parseValidPrincipal(token))
                    .contains(new PlayerPrincipal("TestPlayer", TEST_ROOM, membershipId));

            var claims = Jwts.parser()
                    .verifyWith(TEST_SIGNING_KEY)
                    .clock(() -> Date.from(FIXED_CLOCK.instant()))
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();

            assertThat(claims.get("membershipId", String.class)).isEqualTo(membershipId);
        }

        @Test
        @DisplayName("should produce distinct tokens for different membership IDs")
        void givenDifferentMembershipIds_whenGenerateToken_thenReturnDifferentTokens() {
            String firstToken = jwtService.generateToken("Player1", TEST_ROOM, "membership-A");
            String secondToken = jwtService.generateToken("Player1", TEST_ROOM, "membership-B");

            assertThat(firstToken).isNotEqualTo(secondToken);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   "})
        @DisplayName("should omit membership claim when membership ID is null, empty, or blank")
        void givenBlankOrNullMembershipId_whenGenerateToken_thenOmitMembershipClaim(String membershipId) {
            String token = jwtService.generateToken("Player1", TEST_ROOM, membershipId);

            var claims = Jwts.parser()
                    .verifyWith(TEST_SIGNING_KEY)
                    .clock(() -> Date.from(FIXED_CLOCK.instant()))
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();

            assertThat(claims.get("membershipId", String.class)).isNull();
        }
    }

    @Nested
    @DisplayName("token validation")
    class TokenValidation {

        @Test
        @DisplayName("should accept and parse valid tokens")
        void givenFreshToken_whenParseValidPrincipal_thenReturnPrincipal() {
            String token = jwtService.generateToken("TestPlayer", TEST_ROOM, TEST_MEMBERSHIP_ID);

            assertThat(jwtService.parseValidPrincipal(token))
                    .contains(new PlayerPrincipal("TestPlayer", TEST_ROOM, TEST_MEMBERSHIP_ID));
        }

        @ParameterizedTest(name = "should reject malformed or blank token \"{0}\"")
        @NullAndEmptySource
        @ValueSource(strings = {
                "   ",
                "invalid.token.string",
                "not.a.jwt",
                ".",
                "..",
                "...",
                "malformed"
        })
        void givenMalformedToken_whenParseValidPrincipal_thenReturnEmpty(String malformedToken) {
            assertThat(jwtService.parseValidPrincipal(malformedToken)).isEmpty();
        }

        @Test
        @DisplayName("should reject a tampered token")
        void givenTamperedToken_whenParseValidPrincipal_thenReturnEmpty() {
            String token = jwtService.generateToken("TestPlayer", TEST_ROOM, TEST_MEMBERSHIP_ID);
            String tamperedToken = token.substring(0, token.length() - 5) + "XXXXX";

            assertThat(jwtService.parseValidPrincipal(tamperedToken)).isEmpty();
        }

        @Test
        @DisplayName("should reject a token signed with a different secret")
        void givenTokenSignedWithDifferentSecret_whenParseValidPrincipal_thenReturnEmpty() {
            JwtService otherService = new JwtService(
                    "YW5vdGhlci1kaWZmZXJlbnQtc2VjcmV0LWtleS10aGF0LWlzLWRlZmluaXRl"
                            + "bHktbG9uZy1lbm91Z2gtZm9yLWhtYWMtc2hhLTUxMg==",
                    DEFAULT_EXPIRATION_MILLIS,
                    FIXED_CLOCK);

            String token = otherService.generateToken("TestPlayer", TEST_ROOM, TEST_MEMBERSHIP_ID);

            assertThat(jwtService.parseValidPrincipal(token)).isEmpty();
        }

        @Test
        @DisplayName("should accept token before expiry and reject after advancing MutableClock past expiry")
        void givenExpiredToken_whenParseValidPrincipal_thenReturnEmpty() {
            MutableClock clock = new MutableClock(INITIAL_EPOCH_MS);
            JwtService timedService = new JwtService(TEST_SECRET, 5_000L, clock);
            String token = timedService.generateToken("TestPlayer", TEST_ROOM, TEST_MEMBERSHIP_ID);

            clock.advanceByMillis(4_000L);
            assertThat(timedService.parseValidPrincipal(token)).isPresent();

            clock.advanceByMillis(2_000L);
            assertThat(timedService.parseValidPrincipal(token)).isEmpty();
        }
    }

    @Nested
    @DisplayName("player extraction")
    class PlayerExtraction {

        @ParameterizedTest(name = "should extract player name \"{0}\"")
        @ValueSource(strings = {"Player1", "Player2", "Alice", "Bob", "Admin"})
        void givenValidToken_whenParseValidPrincipal_thenReturnMatchingPlayerName(String playerName) {
            String token = jwtService.generateToken(playerName, TEST_ROOM, TEST_MEMBERSHIP_ID);

            assertThat(jwtService.parseValidPrincipal(token))
                    .isPresent()
                    .get()
                    .extracting(PlayerPrincipal::playerName)
                    .isEqualTo(playerName);
        }

        @Test
        @DisplayName("should extract full principal including room ID and non-blank membership ID")
        void givenValidToken_whenParseValidPrincipal_thenReturnPlayerPrincipal() {
            String playerName = "Alice";
            String token = jwtService.generateToken(playerName, TEST_ROOM, TEST_MEMBERSHIP_ID);

            PlayerPrincipal principal = jwtService.parseValidPrincipal(token).orElseThrow();

            assertThat(principal.playerName()).isEqualTo(playerName);
            assertThat(principal.roomId()).isEqualTo(TEST_ROOM);
            assertThat(principal.membershipId()).isEqualTo(TEST_MEMBERSHIP_ID);
            assertThat(principal.getName()).isEqualTo(playerName + ":" + TEST_ROOM + ":" + TEST_MEMBERSHIP_ID);
        }

        @Test
        @DisplayName("should extract principal recovering exact membership ID")
        void givenTokenWithMembershipId_whenParseValidPrincipal_thenReturnPrincipalWithMembershipId() {
            String membershipId = "session-nonce-789";
            String token = jwtService.generateToken("Alice", TEST_ROOM, membershipId);

            PlayerPrincipal principal = jwtService.parseValidPrincipal(token).orElseThrow();

            assertThat(principal.playerName()).isEqualTo("Alice");
            assertThat(principal.roomId()).isEqualTo(TEST_ROOM);
            assertThat(principal.membershipId()).isEqualTo(membershipId);
            assertThat(principal.getName()).isEqualTo("Alice:" + TEST_ROOM + ":" + membershipId);
        }

        @Test
        @DisplayName("should produce distinct principals for distinct membership IDs")
        void givenDifferentMembershipIds_whenParseValidPrincipal_thenReturnDistinctPrincipals() {
            String tokenA = jwtService.generateToken("Alice", TEST_ROOM, "session-1");
            String tokenB = jwtService.generateToken("Alice", TEST_ROOM, "session-2");

            PlayerPrincipal principalA = jwtService.parseValidPrincipal(tokenA).orElseThrow();
            PlayerPrincipal principalB = jwtService.parseValidPrincipal(tokenB).orElseThrow();

            assertThat(principalA).isNotEqualTo(principalB);
            assertThat(principalA.membershipId()).isEqualTo("session-1");
            assertThat(principalB.membershipId()).isEqualTo("session-2");
        }

        @Test
        @DisplayName("should return empty when token lacks membership claim")
        void givenTokenWithoutMembershipId_whenParseValidPrincipal_thenReturnEmpty() {
            String token = jwtService.generateToken("Alice", TEST_ROOM, null);

            assertThat(jwtService.parseValidPrincipal(token)).isEmpty();
        }

        @Test
        @DisplayName("should return empty when token has blank membership claim")
        void givenTokenWithBlankMembershipId_whenParseValidPrincipal_thenReturnEmpty() {
            String token = Jwts.builder()
                    .subject("Alice")
                    .claim("roomId", TEST_ROOM)
                    .claim("membershipId", "   ")
                    .signWith(TEST_SIGNING_KEY)
                    .compact();

            assertThat(jwtService.parseValidPrincipal(token)).isEmpty();
        }

        @Test
        @DisplayName("should extract membership ID when token uses legacy mid claim key")
        void givenTokenWithMidClaim_whenParseValidPrincipal_thenExtractMidAsMembershipId() {
            String token = Jwts.builder()
                    .subject("Alice")
                    .claim("roomId", TEST_ROOM)
                    .claim("mid", "legacy-mid-123")
                    .signWith(TEST_SIGNING_KEY)
                    .compact();

            PlayerPrincipal principal = jwtService.parseValidPrincipal(token).orElseThrow();

            assertThat(principal.membershipId()).isEqualTo("legacy-mid-123");
        }

        @Test
        @DisplayName("should prefer membershipId over legacy mid claim when both are present")
        void givenTokenWithBothMembershipIdAndMid_whenParseValidPrincipal_thenPreferMembershipId() {
            String token = Jwts.builder()
                    .subject("Alice")
                    .claim("roomId", TEST_ROOM)
                    .claim("membershipId", "primary-mem-id")
                    .claim("mid", "legacy-mid-id")
                    .signWith(TEST_SIGNING_KEY)
                    .compact();

            assertThat(jwtService.parseValidPrincipal(token))
                    .isPresent()
                    .get()
                    .extracting(PlayerPrincipal::membershipId)
                    .isEqualTo("primary-mem-id");
        }
    }

    @Nested
    @DisplayName("service initialization")
    class Initialization {

        @ParameterizedTest(name = "should accept secret \"{0}\"")
        @ValueSource(strings = {
                "Y2VudHVyeS1vbGQtc2VjcmV0LWtleS10aGF0LWlzLWRlZmluaXRlbHktbG9uZy1lbm91Z2gtZm9yLWhtYWMtc2hhLTUxMg==",
                "YW5vdGhlci12YWxpZC1zZWNyZXQtd2l0aC1zcGVjaWFsLWNoYXJzLWV2ZW4tdGhvdWdoLWl0LWlzLWJhc2U2NC1lbmNvZGVkISEh",
                "dmVyeS1sb25nLXNlY3JldC1rZXktdGhhdC1pcy1kZWZpbml0ZWx5LWxvbmct"
                        + "ZW5vdWdoLTEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNA==",
                "MTIzNDU2Nzg5MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDEyMzQ1"
                        + "Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDEyMzQ1Ng=="
        })
        void givenValidSecret_whenInitialise_thenDoNotThrow(String secret) {
            assertThatCode(() -> new JwtService(secret, DEFAULT_EXPIRATION_MILLIS, FIXED_CLOCK))
                    .doesNotThrowAnyException();
        }

        @Test
        @DisplayName("should reject a weak secret key")
        void givenShortSecret_whenInitialise_thenThrowIllegalStateException() {
            assertThatThrownBy(() -> new JwtService("c2hvcnQ=", DEFAULT_EXPIRATION_MILLIS, FIXED_CLOCK))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("JWT secret key parsing failed");
        }

        @Test
        @DisplayName("should reject a malformed non-Base64 secret key")
        void givenMalformedNonBase64Secret_whenInitialise_thenThrowIllegalStateException() {
            assertThatThrownBy(() -> new JwtService("%%%not-valid-base64%%%", DEFAULT_EXPIRATION_MILLIS, FIXED_CLOCK))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("JWT secret key parsing failed");
        }

        @ParameterizedTest(name = "should reject missing secret \"{0}\"")
        @NullAndEmptySource
        @ValueSource(strings = {"  ", "\t", "\n"})
        void givenMissingSecret_whenInitialise_thenThrowIllegalStateException(String secret) {
            assertThatThrownBy(() -> new JwtService(secret, DEFAULT_EXPIRATION_MILLIS, FIXED_CLOCK))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("JWT base64 secret key is missing");
        }
    }

    static Stream<String> specialPlayerNames() {
        return Stream.of(
                "Player with spaces",
                "Player_with_underscores",
                "Player-with-dashes",
                "Player@Name.com",
                "A very long player name that exceeds normal limits but should still be supported "
                        + "by the token generator",
                "Player123!@#");
    }
}
