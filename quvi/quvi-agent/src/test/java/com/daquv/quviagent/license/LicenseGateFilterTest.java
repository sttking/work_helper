package com.daquv.quviagent.license;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — quvi-data 와 같다. License 가 서비스를 거절하는 동안 상태 경로 밖의 모든 요청은 이 관문에서 끝나고 안쪽(인증·controller·DB)에
 *          닿지 않는다. 같은 거절 문구를 REST 는 403 본문으로, MCP 의 {@code tools/call} 은 도구 결과의 오류로, 그 밖의 MCP
 *          요청(initialize 등)은 JSON-RPC 오류로 받는다. 서비스하는 동안은 그대로 지난다.
 *
 * Rule: DEP-D23
 */
class LicenseGateFilterTest {

    private static final String REFUSAL = "License 가 2027-12-31 에 만료됐습니다(Acme) — 새 License 를 .env 의 QUVI_LICENSE 에 넣고 재기동하세요.";
    private final ObjectMapper json = new ObjectMapper();
    private final DeploymentLicense license = mock(DeploymentLicense.class);
    private final LicenseGateFilter filter = new LicenseGateFilter(license, json);

    @Test
    void restIsRefusedWithTheMessageAndNeverReachesInside() throws Exception {
        when(license.refusal()).thenReturn(REFUSAL);
        Reached reached = new Reached();

        MockHttpServletResponse response = run(request("POST", "/api/sessions", "{}"), reached);

        assertThat(reached.get()).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(body(response).path("message").asText()).isEqualTo(REFUSAL);
        assertThat(body(response).path("code").asText()).isEqualTo(LicenseGateFilter.CODE);
    }

    @Test
    void anMcpToolCallGetsTheRefusalAsItsToolResult() throws Exception {
        when(license.refusal()).thenReturn(REFUSAL);
        Reached reached = new Reached();

        MockHttpServletResponse response = run(request("POST", "/mcp-relay",
                "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/call\",\"params\":{\"name\":\"ExecuteSql\"}}"), reached);

        assertThat(reached.get()).isFalse();
        assertThat(response.getStatus()).isEqualTo(200);
        JsonNode answer = body(response);
        assertThat(answer.path("id").asInt()).isEqualTo(7);
        assertThat(answer.path("result").path("isError").asBoolean()).isTrue();
        assertThat(answer.path("result").path("content").get(0).path("text").asText()).isEqualTo(REFUSAL);
    }

    @Test
    void anyOtherMcpRequestGetsAJsonRpcError() throws Exception {
        when(license.refusal()).thenReturn(REFUSAL);

        JsonNode answer = body(run(request("POST", "/mcp-relay",
                "{\"jsonrpc\":\"2.0\",\"id\":\"a\",\"method\":\"initialize\"}"), new Reached()));

        assertThat(answer.path("id").asText()).isEqualTo("a");
        assertThat(answer.path("error").path("code").asInt()).isEqualTo(LicenseGateFilter.JSON_RPC_REFUSED);
        assertThat(answer.path("error").path("message").asText()).isEqualTo(REFUSAL);
    }

    @Test
    void oauthTokenIssuanceIsBehindTheSameGate() throws Exception {
        when(license.refusal()).thenReturn(REFUSAL);
        Reached reached = new Reached();

        MockHttpServletResponse response = run(request("POST", "/oauth/token", "grant_type=refresh_token"), reached);

        assertThat(reached.get()).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
    }

    @Test
    void statusPathsStayOpen() throws Exception {
        when(license.refusal()).thenReturn(REFUSAL);
        for (String path : List.of("/health/live", "/health/ready", "/info")) {
            Reached reached = new Reached();
            run(request("GET", path, null), reached);
            assertThat(reached.get()).as(path).isTrue();
        }
    }

    @Test
    void servingPassesEverythingThrough() throws Exception {
        when(license.refusal()).thenReturn(null);
        Reached reached = new Reached();

        run(request("POST", "/mcp-relay", "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}"), reached);

        assertThat(reached.get()).isTrue();
    }

    private MockHttpServletResponse run(MockHttpServletRequest request, Reached reached) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = (req, res) -> reached.set(true);
        filter.doFilter(request, response, chain);
        return response;
    }

    private static MockHttpServletRequest request(String method, String path, String body) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        if (body != null) {
            request.setContent(body.getBytes(StandardCharsets.UTF_8));
        }
        return request;
    }

    private JsonNode body(MockHttpServletResponse response) throws Exception {
        return json.readTree(response.getContentAsString(StandardCharsets.UTF_8));
    }

    private static final class Reached extends AtomicBoolean {
    }
}
