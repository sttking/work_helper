package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * invariant — when the relay has a listener of its own, its port answers the relay path and nothing else, and the agent's API port
 * does not answer the relay path; the path is judged raw and decoded, so a dot-segment cannot carry a request from one door to the other.
 *
 * Rule: SBX-I14
 */
class RelayDoorFilterTest {

    private static final int RELAY = 18443;
    private static final int API = 8020;

    private int answer(int port, String uri, String servletPath, String pathInfo) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
        request.setLocalPort(port);
        request.setServletPath(servletPath);
        request.setPathInfo(pathInfo);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        new RelayDoorFilter(RELAY).doFilter(request, response, chain);
        return chain.getRequest() != null ? 200 : response.getStatus();
    }

    @Test
    void theRelayPortAnswersOnlyTheRelayPath() throws Exception {
        assertThat(answer(RELAY, "/mcp-relay", "/mcp-relay", null)).isEqualTo(200);
        assertThat(answer(RELAY, "/api/sessions", "/api/sessions", null)).isEqualTo(404);
        assertThat(answer(RELAY, "/mcp-relay/../api/auth/x", "/api/auth/x", null)).as("a dot-segment is not the relay").isEqualTo(404);
        assertThat(answer(RELAY, "/mcp-relay/", "/mcp-relay/", null)).isEqualTo(404);
    }

    @Test
    void theApiPortDoesNotAnswerTheRelayPath() throws Exception {
        assertThat(answer(API, "/api/sessions", "/api/sessions", null)).isEqualTo(200);
        assertThat(answer(API, "/mcp-relay", "/mcp-relay", null)).isEqualTo(404);
        assertThat(answer(API, "/api/../mcp-relay", "/mcp-relay", null)).as("decoded to the relay path").isEqualTo(404);
    }

    @Test
    void thePortOfItsOwnIsRefusedWhenItIsTheApiPortAndOffWhenEmpty() {
        assertThat(RelayListenerConfig.portOf(new MockEnvironment())).isZero();
        assertThat(RelayListenerConfig.portOf(new MockEnvironment().withProperty("quvi.agent.orchestrator.relay-port", "18443")))
                .isEqualTo(18443);
        assertThatThrownBy(() -> RelayListenerConfig.portOf(new MockEnvironment()
                .withProperty("quvi.agent.orchestrator.relay-port", "8020"))).isInstanceOf(IllegalStateException.class);
    }
}
