package com.daquv.quvi.controller;

import com.daquv.quvi.QuviApplication;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.ApiKeyFixtures;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.service.auth.SignedKeyVerifier;
import com.daquv.quvi.service.mcp.oauth.PkceUtil;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.daquv.quvi.fixture.TestConstants.*;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: boundary — the real filter chain and controller serve every MCP path as one surface: a token for the door opens
 * it and its session continues on the other path, 2-layer credentials do not, a person with no operator role gets in but is
 * given no operator tool, and chat's Orchestrator stays on the data surface. The former operator door's path is no door:
 * no token is issued for it and a call to it reaches nothing.
 *
 * Rule: MSF-OD1, MSF-OD2, MSF-OD5
 */
@SpringBootTest(
        classes = {QuviApplication.class, McpServerBoundaryTest.DisableWebSocketConfig.class},
        properties = {
                "quvi.mcp-server.enabled=true",
                // 이 컨텍스트를 나눠 쓰는 클래스가 모두 같은 목록을 든다(SpringContextBudgetTest) — 함께 움직인다.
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
class McpOneDoorBoundaryTest {

    private static final String NO_ROLE_USER = "one-door-asker";
    private static final String REDIRECT = "http://127.0.0.1:33418/callback";
    private static final String INIT_BODY =
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}";
    private static final String PING_BODY = "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"ping\"}";
    private static final String CALL_EDIT_TABLE_BODY = "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\","
            + "\"params\":{\"name\":\"EditTable\",\"arguments\":{\"tableName\":\"t\"}}}";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private McpOAuthServer oauth;

    @Autowired
    private UserRoleRepository userRoleRepository;

    @Autowired
    private ApiKeyRepository apiKeyRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @MockBean
    private SignedKeyVerifier signedKeyVerifier;

    @BeforeEach
    void seed() {
        when(signedKeyVerifier.verify(anyString())).thenReturn(true);
        apiKeyRepository.save(ApiKeyFixtures.createApiKey());
        for (String userId : List.of(USER_ID, NO_ROLE_USER)) {
            userRepository.save(User.builder()
                    .userId(userId)
                    .userPwd(UserFixtures.encodedPassword(passwordEncoder, USER_PASSWORD))
                    .userNm(USER_NAME)
                    .build());
        }
        UserFixtures.grant(userRoleRepository, USER_ID, UserFixtures.OPERATOR_ROLES);
    }

    @Test
    void aTokenForTheDoor_opensOneSession_thatEveryPathContinues() throws Exception {
        String token = personToken(USER_ID, oauth.issuer() + McpServer.ENDPOINT_DATA);

        String session = mockMvc.perform(post(McpServer.ENDPOINT_DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .content(INIT_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.serverInfo.name").value(McpSurface.ONE.getServerName()))
                .andExpect(jsonPath("$.result.capabilities.prompts").exists())
                .andExpect(jsonPath("$.result.instructions").value(containsString(McpServer.QUVIBOT_SKILL)))
                .andReturn().getResponse().getHeader(McpServer.SESSION_HEADER);

        for (String path : List.of(McpServer.ENDPOINT_DATA, McpServer.ENDPOINT_LEGACY)) {
            mockMvc.perform(post(path)
                            .contentType(MediaType.APPLICATION_JSON)
                            .header(McpServer.SESSION_HEADER, session)
                            .header("Authorization", "Bearer " + token)
                            .content(PING_BODY))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.error").doesNotExist());
        }
    }

    @Test
    void twoLayerCredentialsDoNotOpenTheOneDoor() throws Exception {
        mockMvc.perform(post(McpServer.ENDPOINT_DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + API_KEY_VALUE)
                        .header("X-Quvi-User-Id", USER_ID)
                        .header("X-Quvi-Passcode", USER_PASSWORD)
                        .content(INIT_BODY))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void aPersonWithNoOperatorRole_getsIn_butIsGivenNoOperatorTool() throws Exception {
        String token = personToken(NO_ROLE_USER, oauth.issuer() + McpServer.ENDPOINT_DATA);

        String session = mockMvc.perform(post(McpServer.ENDPOINT_LEGACY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .content(INIT_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.instructions").value(containsString(McpServer.QUVIBOT_SKILL)))
                .andReturn().getResponse().getHeader(McpServer.SESSION_HEADER);

        mockMvc.perform(post(McpServer.ENDPOINT_DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(McpServer.SESSION_HEADER, session)
                        .header("Authorization", "Bearer " + token)
                        .content(CALL_EDIT_TABLE_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(true))
                .andExpect(jsonPath("$.result.content[0].text").value(containsString("does not carry EditTable")));
    }

    @Test
    void chatsOrchestratorStaysOnTheDataSurface() throws Exception {
        String token = oauth.firstPartyAccess(USER_ID, McpSurface.DATA, null);

        mockMvc.perform(post(McpServer.ENDPOINT_DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .content(INIT_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.instructions").value(not(containsString(McpServer.QUVIBOT_SKILL))));
    }

    /** The former operator door's path is not a path of the door: no token is issued for it, and a call to it reaches no handler. */
    @Test
    void theFormerOperatorPathIsNoDoor() throws Exception {
        String former = "/mcp/quvibot";
        assertThatThrownBy(() -> personToken(USER_ID, oauth.issuer() + former))
                .isInstanceOf(McpOAuthServer.OAuthError.class).hasMessageContaining("unknown resource");

        mockMvc.perform(post(former)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + API_KEY_VALUE)
                        .header("X-Quvi-User-Id", USER_ID)
                        .header("X-Quvi-Passcode", USER_PASSWORD)
                        .content(INIT_BODY))
                .andExpect(status().isNotFound());
    }

    // 사람이 client 에 동의해 내준 token — 동의 화면 뒤의 code 를 바꾼 것이다.
    private String personToken(String userId, String resource) {
        String clientId = (String) oauth.register(Map.of("client_name", "Claude Code",
                "redirect_uris", List.of(REDIRECT))).get("client_id");
        String verifier = PkceUtil.newVerifier();
        Map<String, String> params = new LinkedHashMap<>();
        params.put("response_type", "code");
        params.put("client_id", clientId);
        params.put("redirect_uri", REDIRECT);
        params.put("code_challenge", PkceUtil.challengeS256(verifier));
        params.put("code_challenge_method", "S256");
        params.put("resource", resource);
        params.put("state", "s");
        String code = oauth.issueCode(userId, oauth.validateAuthorize(params), null);
        return oauth.token(Map.of("grant_type", "authorization_code", "client_id", clientId, "code", code,
                "redirect_uri", REDIRECT, "code_verifier", verifier), null).accessToken();
    }
}
