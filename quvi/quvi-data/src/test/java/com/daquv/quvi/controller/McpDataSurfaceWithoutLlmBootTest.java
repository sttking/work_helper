package com.daquv.quvi.controller;

import static com.daquv.quvi.fixture.TestConstants.USER_PASSWORD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.QuviApplication;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.ApiKeyFixtures;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.auth.SignedKeyVerifier;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;

/**
 * Purpose: boundary — quvi-data starts with no LLM configured and serves its data surface over real MCP: the list holds
 * only the tools that run no LLM, a call to a dropped tool is a call to an unknown tool, a remaining tool answers, and
 * the instructions point at no dropped tool.
 *
 * Rule: MSF-I14, DEP-D22
 */
// McpServerBoundaryTest 의 컨텍스트를 나눠 쓴다 — 같은 부트 property·DB 이름·MockBean 이다(SpringContextBudgetTest).
@SpringBootTest(
        classes = {QuviApplication.class, McpServerBoundaryTest.DisableWebSocketConfig.class},
        properties = {
                "quvi.mcp-server.enabled=true",
                "quvi.mcp-server.stream-enabled=true",
                "quvi.mcp-event.enabled=true",
                "quvi.auth.login-pause.max-failures=0",
                "spring.main.allow-bean-definition-overriding=true"
        }
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ResourceLock("h2-mcp-server-boundary")
@Transactional
@TestPropertySource(properties = TestDatabases.OWN + "mcp-server-boundary" + TestDatabases.OPTIONS)
class McpDataSurfaceWithoutLlmBootTest {

    private static final String DATA = "/mcp/data";
    private static final String USER_ID = "no-llm-user";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private SignedKeyVerifier signedKeyVerifier;

    @Autowired
    private ApiKeyRepository apiKeyRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private McpOAuthServer oauth;

    @Autowired
    private SettingService settingService;

    @BeforeEach
    void seed() {
        when(signedKeyVerifier.verify(anyString())).thenReturn(true);
        apiKeyRepository.save(ApiKeyFixtures.createApiKey());
        userRepository.save(User.builder()
                .userId(USER_ID)
                .userPwd(UserFixtures.encodedPassword(passwordEncoder, USER_PASSWORD))
                .userNm("no llm user")
                .build());
    }

    @Test
    void theDataSurfaceOffersOnlyToolsThatRunNoLlm() throws Exception {
        String token = oauth.firstPartyAccess(USER_ID, McpSurface.DATA, null);
        String session = mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .content(rpc(1, "initialize", "{}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.instructions").value(containsString("ExecuteSql")))
                .andExpect(jsonPath("$.result.instructions").value(not(containsString("AskData"))))
                .andReturn().getResponse().getHeader("Mcp-Session-Id");

        String tools = mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", session)
                        .header("Authorization", "Bearer " + token)
                        .content(rpc(2, "tools/list", "{}")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(tools).contains("\"ListTables\"", "\"MakeDataResponse\"", "\"CreateDataEndpoint\"")
                .doesNotContain("\"AskData\"", "\"GetAnswer\"", "\"CancelAnswer\"", "\"AddToAnswer\"",
                        "\"GetResultPage\"");

        mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", session)
                        .header("Authorization", "Bearer " + token)
                        .content(rpc(3, "tools/call", "{\"name\":\"AskData\",\"arguments\":{\"question\":\"rows?\"}}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error.code").value(-32602));

        mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", session)
                        .header("Authorization", "Bearer " + token)
                        .content(rpc(4, "tools/call", "{\"name\":\"ListDataEndpoints\",\"arguments\":{}}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error").doesNotExist())
                .andExpect(jsonPath("$.result.isError").value(not(true)));
    }

    private static String rpc(int id, String method, String params) {
        return "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"method\":\"" + method + "\",\"params\":" + params + "}";
    }
}
