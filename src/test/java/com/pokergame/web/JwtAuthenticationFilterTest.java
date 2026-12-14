package com.pokergame.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pokergame.runtime.MdcKeys;
import com.pokergame.testutil.MutableClock;
import jakarta.servlet.FilterChain;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.ObjectMapper;

/** Unit tests for {@link JwtAuthenticationFilter}, with a real {@link JwtService}. */
@Tag("unit")
@DisplayName("JwtAuthenticationFilter")
class JwtAuthenticationFilterTest {

    private static final String TEST_SECRET =
            "Y2VudHVyeS1vbGQtc2VjcmV0LWtleS10aGF0LWlzLWRlZmluaXRlbHktbG9uZy1lbm91Z2gtZm9yLWhtYWMtc2hhLTUxMg==";

    private final JwtService jwtService = new JwtService(TEST_SECRET, 3_600_000L,
            new MutableClock(1_700_000_000_000L));
    private final JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtService, new ObjectMapper());

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        MDC.clear();
    }

    @Test
    @DisplayName("should allow anonymous pass-through when Authorization header is missing")
    void givenMissingToken_whenDoFilter_thenPassesThroughWithoutTouchingSecurityContext() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = new MockFilterChain();

        filter.doFilterInternal(request, response, filterChain);

        assertThat(filterChain.getRequest()).isNotNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Basic dXNlcjpwYXNz", "Bearer"})
    @DisplayName("should pass through non-Bearer Authorization headers without validating JWT")
    void givenNonBearerHeader_whenDoFilter_thenPassesThroughWithoutTouchingJwtService(String headerValue)
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", headerValue);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = new MockFilterChain();

        filter.doFilterInternal(request, response, filterChain);

        assertThat(filterChain.getRequest()).isNotNull();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    @DisplayName("should populate SecurityContext and MDC during filterChain and clear MDC afterward")
    void givenValidToken_whenDoFilter_thenPopulatesSecurityContextAndMdcDuringChainAndClearsMdcAfter()
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + jwtService.generateToken("Alice", "room-123", "mem-1"));
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> observedRoomId = new AtomicReference<>();
        AtomicReference<String> observedPlayerName = new AtomicReference<>();
        FilterChain chain = (req, res) -> {
            observedRoomId.set(MDC.get(MdcKeys.ROOM_ID));
            observedPlayerName.set(MDC.get(MdcKeys.PLAYER_NAME));
        };

        filter.doFilterInternal(request, response, chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal())
                .isEqualTo(new PlayerPrincipal("Alice", "room-123", "mem-1"));
        assertThat(observedRoomId.get()).isEqualTo("room-123");
        assertThat(observedPlayerName.get()).isEqualTo("Alice");
        assertThat(MDC.get(MdcKeys.ROOM_ID)).isNull();
        assertThat(MDC.get(MdcKeys.PLAYER_NAME)).isNull();
    }

    @Test
    @DisplayName("should clear MDC even when downstream filter chain throws an exception")
    void givenDownstreamException_whenDoFilter_thenClearsMdcInFinally() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer " + jwtService.generateToken("Alice", "room-123", "mem-1"));
        MockHttpServletResponse response = new MockHttpServletResponse();
        RuntimeException failure = new IllegalStateException("downstream failure");
        FilterChain failingChain = (req, res) -> {
            assertThat(MDC.get(MdcKeys.ROOM_ID)).isEqualTo("room-123");
            assertThat(MDC.get(MdcKeys.PLAYER_NAME)).isEqualTo("Alice");
            throw failure;
        };

        assertThatThrownBy(() -> filter.doFilterInternal(request, response, failingChain)).isSameAs(failure);

        assertThat(MDC.get(MdcKeys.ROOM_ID)).isNull();
        assertThat(MDC.get(MdcKeys.PLAYER_NAME)).isNull();
    }

    @Test
    void givenRoomLeftOnTheThread_whenAnAnonymousRequestRuns_thenItCarriesNoRoomOrPlayerAndTheOldValuesComeBack()
            throws Exception {
        MDC.put(MdcKeys.ROOM_ID, "stale-room");
        MDC.put(MdcKeys.PLAYER_NAME, "stale-player");
        AtomicReference<String> observedRoomId = new AtomicReference<>("unset");
        AtomicReference<String> observedPlayerName = new AtomicReference<>("unset");
        FilterChain chain = (req, res) -> {
            observedRoomId.set(MDC.get(MdcKeys.ROOM_ID));
            observedPlayerName.set(MDC.get(MdcKeys.PLAYER_NAME));
        };

        filter.doFilterInternal(new MockHttpServletRequest(), new MockHttpServletResponse(), chain);

        assertThat(observedRoomId.get()).isNull();
        assertThat(observedPlayerName.get()).isNull();
        assertThat(MDC.get(MdcKeys.ROOM_ID)).isEqualTo("stale-room");
        assertThat(MDC.get(MdcKeys.PLAYER_NAME)).isEqualTo("stale-player");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Bearer expired-or-malformed-token", "Bearer "})
    @DisplayName("should set 401 and halt chain when Authorization header contains empty or invalid Bearer token")
    void givenInvalidOrEmptyBearerToken_whenDoFilter_thenSets401AndHaltsChain(String authHeader) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", authHeader);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = new MockFilterChain();

        filter.doFilterInternal(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentType()).contains("application/problem+json");
        assertThat(response.getContentAsString())
                .contains("\"status\":401")
                .contains("\"title\":\"Unauthorized\"")
                .contains("\"detail\":\"Session expired or invalid token\"");
        assertThat(filterChain.getRequest()).isNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }
}
