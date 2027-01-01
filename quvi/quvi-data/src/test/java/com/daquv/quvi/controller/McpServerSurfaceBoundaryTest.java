package com.daquv.quvi.controller;

import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.QuviApplication;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.ApiKeyFixtures;
import com.daquv.quvi.fixture.McpPersonTokens;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.auth.SignedKeyVerifier;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static com.daquv.quvi.fixture.TestConstants.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.daquv.quvi.fixture.TestDatabases;
import org.springframework.test.context.TestPropertySource;

/**
 * Purpose: boundary — a connection stands on one surface for its whole life, and the catalog it is served is that
 * surface's. Every path ({@code /mcp/data}, {@code /mcp}) is the one door unless the token is
 * chat's own (a first-party token), which stands on the data surface:
 * <ol>
 *   <li>a session id that arrives for the other surface is unknown — 404, so the client initializes again; the check
 *       compares surfaces, not path strings</li>
 *   <li>the data surface refuses the operator tools as unknown tools, while the one door serves the data half</li>
 * </ol>
 *
 * <p>The content of {@code tools/list} is not read here — this fixture has no DB connection or Semantic Layer to
 * assemble a catalog. The allow-list is locked through {@code tools/call}, which works without them.
 *
 * Rule: MSF-A3, MSF-C1, MSF-C2, MSF-I9, MSF-I10, MSF-I12, MSF-T4, MSF-T6
 */
@SpringBootTest(
        classes = {QuviApplication.class, McpServerBoundaryTest.DisableWebSocketConfig.class},
        properties = {
                "quvi.mcp-server.enabled=true",
                // 수신 스트림은 default off 다 — 이 컨텍스트가 잠그는 GET 계약을 보려면 켜야 한다.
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
class McpServerSurfaceBoundaryTest {

    private static final String DOOR = "/mcp";
    private static final String DATA = "/mcp/data";

    private static final String INIT_BODY =
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}";
    private static final String TOOLS_LIST_BODY =
            "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\",\"params\":{}}";
    /** An operator tool — the data surface must not run it. */
    private static final String CALL_EDIT_TABLE_BODY =
            "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":"
                    + "{\"name\":\"EditTable\",\"arguments\":{}}}";
    private static final String CALL_EXECUTE_SQL_BODY =
            "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\",\"params\":"
                    + "{\"name\":\"ExecuteSql\",\"arguments\":{\"sql\":\"SELECT 1\"}}}";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRoleRepository userRoleRepository;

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

    @BeforeEach
    void seed() {
        when(signedKeyVerifier.verify(anyString())).thenReturn(true);
        apiKeyRepository.save(ApiKeyFixtures.createApiKey());
        userRepository.save(User.builder()
                .userId(USER_ID)
                .userPwd(UserFixtures.encodedPassword(passwordEncoder, USER_PASSWORD))
                .userNm(USER_NAME)
                .build());
        UserFixtures.grant(userRoleRepository, USER_ID, UserFixtures.OPERATOR_ROLES);
    }

    /**
     * session 은 열린 표면에서만 산다. 신원은 같아도 카탈로그·state 가 다른 표면이라, session id 하나로 양쪽을 부를 수
     * 있으면 안 된다. 404 를 주면 client 는 규약대로 그 경로에서 새 session 을 연다. 각 호출에 맞는 token 을 실어 보내므로
     * 404 는 인증이 아니라 표면 비교에서 나온다.
     */
    @Test
    void aSessionFromAnotherSurfaceIsNotFound() throws Exception {
        String chatToken = oauth.firstPartyAccess(USER_ID, McpSurface.DATA, null);
        String personToken = McpPersonTokens.of(oauth, USER_ID);

        String dataSession = initialize(DATA, chatToken);
        mockMvc.perform(post(DOOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", dataSession)
                        .header("Authorization", "Bearer " + personToken)
                        .content(TOOLS_LIST_BODY))
                .andExpect(status().isNotFound());

        String doorSession = initialize(DOOR, personToken);
        mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", doorSession)
                        .header("Authorization", "Bearer " + chatToken)
                        .content(TOOLS_LIST_BODY))
                .andExpect(status().isNotFound());
    }

    /**
     * allow-list 는 표면별이다 — 데이터 표면에서 operator tools 의 이름은 모르는 tool(JSON-RPC {@code -32602})이다. 이 allow-list 가
     * 빠지면 핸들러 목록 끝의 외부 MCP 도구 패스스루가 모르는 이름을 받아 실행한다.
     */
    @Test
    void theDataSurfaceRefusesTheOperatorTools() throws Exception {
        String token = oauth.firstPartyAccess(USER_ID, McpSurface.DATA, null);
        String dataSession = initialize(DATA, token);
        mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", dataSession)
                        .header("Authorization", "Bearer " + token)
                        .content(CALL_EDIT_TABLE_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error.code").value(-32602))
                .andExpect(jsonPath("$.error.message").value("Unknown tool: EditTable"))
                .andExpect(jsonPath("$.result").doesNotExist());
    }

    /** 문 하나는 데이터 도구를 낸다 — 어느 경로로 열어도 {@code ExecuteSql} 은 모르는 tool 이 아니다(실행 결과는 fixture 사정으로 isError). */
    @Test
    void theOneDoorServesTheDataHalf_onEveryPath() throws Exception {
        String token = McpPersonTokens.of(oauth, USER_ID);
        for (String path : new String[]{DOOR, DATA}) {
            String session = initialize(path, token);
            mockMvc.perform(post(path)
                            .contentType(MediaType.APPLICATION_JSON)
                            .header("Mcp-Session-Id", session)
                            .header("Authorization", "Bearer " + token)
                            .content(CALL_EXECUTE_SQL_BODY))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.error").doesNotExist())
                    .andExpect(jsonPath("$.result.content[0].text").exists());
        }
    }

    private String initialize(String path, String token) throws Exception {
        return mockMvc.perform(post(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .content(INIT_BODY))
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader("Mcp-Session-Id");
    }
}
