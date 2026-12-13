package com.pokergame.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

@Tag("unit")
class RecoveryTrafficGateTest {

    private final AtomicBoolean recoveryFinished = new AtomicBoolean();
    private final RecoveryTrafficGate gate = new RecoveryTrafficGate(recoveryFinished::get);

    @Test
    void givenRecoveryRunning_whenAnApiRequestArrives_thenServiceUnavailableAndTheChainIsNotCalled()
            throws Exception {
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        gate.doFilterInternal(new MockHttpServletRequest("POST", "/api/room/create"), response, chain);

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getErrorMessage()).isEqualTo("Recovery is not complete");
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void givenRecoveryRunning_whenAWebSocketHandshakeArrives_thenServiceUnavailable() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        gate.doFilterInternal(new MockHttpServletRequest("GET", "/ws"), response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(503);
    }

    @Test
    void givenRecoveryRunning_whenTheHealthCheckArrives_thenItPasses() throws Exception {
        MockFilterChain chain = new MockFilterChain();

        gate.doFilterInternal(new MockHttpServletRequest("GET", "/actuator/health"), new MockHttpServletResponse(),
                chain);

        assertThat(chain.getRequest()).isNotNull();
    }

    @Test
    void givenRecoveryFinished_whenAnApiRequestArrives_thenItPasses() throws Exception {
        recoveryFinished.set(true);
        MockFilterChain chain = new MockFilterChain();
        MockHttpServletResponse response = new MockHttpServletResponse();

        gate.doFilterInternal(new MockHttpServletRequest("GET", "/api/room/room-1"), response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isNotNull();
    }
}
