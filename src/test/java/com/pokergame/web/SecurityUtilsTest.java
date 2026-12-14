package com.pokergame.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.Principal;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

/** Unit tests for {@link SecurityUtils}. */
@Tag("unit")
class SecurityUtilsTest {

    private final PlayerPrincipal playerPrincipal = new PlayerPrincipal("Alice", "room-123", "mem-1");

    @Test
    void givenDirectPlayerPrincipal_whenGetPlayer_thenReturnsIt() {
        PlayerPrincipal result = SecurityUtils.getPlayer(playerPrincipal);

        assertThat(result).isSameAs(playerPrincipal);
    }

    @Test
    void givenAuthenticationWrapper_whenGetPlayer_thenExtractsPlayerPrincipal() {
        Authentication auth = new UsernamePasswordAuthenticationToken(playerPrincipal, null);

        PlayerPrincipal result = SecurityUtils.getPlayer(auth);

        assertThat(result).isSameAs(playerPrincipal);
    }

    @Test
    void givenNonPlayerPrincipal_whenGetPlayer_thenThrowsUnauthorisedActionException() {
        Principal nonPlayerPrincipal = () -> "unknown";

        assertThatThrownBy(() -> SecurityUtils.getPlayer(nonPlayerPrincipal))
                .isInstanceOf(UnauthorisedActionException.class)
                .hasMessage("Invalid authentication principal");
    }

    @Test
    void givenAuthenticationWithNonPlayerPrincipal_whenGetPlayer_thenThrowsUnauthorisedActionException() {
        Authentication anonymous = new UsernamePasswordAuthenticationToken("anonymousUser", null);

        assertThatThrownBy(() -> SecurityUtils.getPlayer(anonymous))
                .isInstanceOf(UnauthorisedActionException.class)
                .hasMessage("Invalid authentication principal");
    }

    @Test
    void givenNullPrincipal_whenGetPlayer_thenThrowsUnauthorisedActionException() {
        assertThatThrownBy(() -> SecurityUtils.getPlayer(null))
                .isInstanceOf(UnauthorisedActionException.class)
                .hasMessage("Invalid authentication principal");
    }

    @Test
    void givenDirectPlayerPrincipal_whenGetPlayerOrNull_thenReturnsIt() {
        assertThat(SecurityUtils.getPlayerOrNull(playerPrincipal)).isSameAs(playerPrincipal);
    }

    @Test
    void givenAuthenticationWrapper_whenGetPlayerOrNull_thenExtractsPlayerPrincipal() {
        Authentication auth = new UsernamePasswordAuthenticationToken(playerPrincipal, null);

        assertThat(SecurityUtils.getPlayerOrNull(auth)).isSameAs(playerPrincipal);
    }

    @Test
    void givenNonPlayerPrincipal_whenGetPlayerOrNull_thenReturnsNull() {
        Principal nonPlayerPrincipal = () -> "unknown";

        assertThat(SecurityUtils.getPlayerOrNull(nonPlayerPrincipal)).isNull();
    }

    @Test
    void givenAuthenticationWithNonPlayerPrincipal_whenGetPlayerOrNull_thenReturnsNull() {
        Authentication anonymous = new UsernamePasswordAuthenticationToken("anonymousUser", null);

        assertThat(SecurityUtils.getPlayerOrNull(anonymous)).isNull();
    }

    @Test
    void givenNullPrincipal_whenGetPlayerOrNull_thenReturnsNull() {
        assertThat(SecurityUtils.getPlayerOrNull(null)).isNull();
    }

    @Test
    void givenTrustProxyFalseAndForwardedHeader_whenGetClientIp_thenReturnsRemoteAddr() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("192.168.1.50");
        request.addHeader("X-Forwarded-For", "203.0.113.195");

        assertThat(SecurityUtils.getClientIp(request, false)).isEqualTo("192.168.1.50");
    }

    @ParameterizedTest
    @ValueSource(strings = { " 203.0.113.195 ", " 203.0.113.195 , 70.41.3.18, 150.172.238.178" })
    void givenTrustProxyTrueWithForwardedHeader_whenGetClientIp_thenExtractsFirstIp(String forwardedHeader) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("X-Forwarded-For", forwardedHeader);

        assertThat(SecurityUtils.getClientIp(request, true)).isEqualTo("203.0.113.195");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { "   ", ",", " , ", ", 10.0.0.1" })
    void givenTrustProxyTrueWithMissingOrMalformedHeader_whenGetClientIp_thenFallsBackToRemoteAddr(String xfHeader) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");
        if (xfHeader != null) {
            request.addHeader("X-Forwarded-For", xfHeader);
        }

        assertThat(SecurityUtils.getClientIp(request, true)).isEqualTo("127.0.0.1");
    }
}
