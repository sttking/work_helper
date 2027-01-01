package com.daquv.quviweb.agent;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.util.unit.DataSize;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** boundary — an agent that cannot be reached, or was never configured, answers in the contract's error envelope as a 502 and names no address.
 *
 * Rule: DEP-D20
 */
class AgentUnreachableTest {

    private final ObjectMapper json = new ObjectMapper();

    private MockHttpServletResponse call(String agentUrl) throws Exception {
        AgentProxySettings settings = new AgentProxySettings(agentUrl, DataSize.ofMegabytes(15), 1000, 1000, 1000);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/sessions");
        MockHttpServletResponse response = new MockHttpServletResponse();
        new AgentProxy(settings, json).forward(request, response);
        return response;
    }

    @Test
    void aClosedPortIsA502WithTheEnvelope() throws Exception {
        MockHttpServletResponse res = call("http://127.0.0.1:1");

        assertThat(res.getStatus()).isEqualTo(502);
        JsonNode envelope = json.readTree(res.getContentAsString());
        assertThat(envelope.get("code").asText()).isEqualTo("agent.unreachable");
        assertThat(envelope.get("retryable").asBoolean()).isTrue();
        assertThat(res.getContentAsString()).doesNotContain("127.0.0.1");
    }

    @Test
    void noAgentAddressIsA502WithTheEnvelope() throws Exception {
        MockHttpServletResponse res = call("");

        assertThat(res.getStatus()).isEqualTo(502);
        assertThat(json.readTree(res.getContentAsString()).get("code").asText()).isEqualTo("agent.unreachable");
    }
}
