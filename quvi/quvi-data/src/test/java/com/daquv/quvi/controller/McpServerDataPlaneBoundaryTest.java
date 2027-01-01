package com.daquv.quvi.controller;

import com.daquv.quvi.QuviApplication;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.ApiKeyFixtures;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.auth.SignedKeyVerifier;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService;
import com.daquv.quvi.service.mcp.server.McpDataResponseTool;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthTokens;
import com.daquv.quvi.fixture.UserFixtures;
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

import java.util.UUID;

import static com.daquv.quvi.fixture.TestConstants.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purpose: boundary — 데이터 표면({@code /mcp/data})의 신원·session 계약. 이 표면의 신원은 사람이 동의해 client 에 내준
 * access token 이다:
 * <ol>
 *   <li>token 없이는 session 이 열리지 않고, 401 의 {@code WWW-Authenticate} 가 authorization server 를 가리킨다</li>
 *   <li>위임 헤더(api key + {@code X-Quvi-User-Id})는 이 표면에서 신원이 아니다</li>
 *   <li>token 은 이 서버의 주소 몫이다 — 다른 주소(audience)를 가리키는 token 은 거절된다</li>
 *   <li>session 은 한 사람의 것이다 — 다른 사람의 token 은 같은 session 에서 거절된다</li>
 *   <li>등록되지 않은 사용자는 token 이 있어도 들어오지 못한다</li>
 *   <li>customer 가 통과한다 — 운영 역할을 가리는 문은 이 표면에 없다</li>
 *   <li>tool 인자가 틀린 호출은 HTTP 오류가 아니라 {@code result.isError} 다 — client 가 사유를 읽는다</li>
 *   <li>tool 이 잡지 못한 실패도 HTTP 오류가 아니라 {@code result.isError} 다</li>
 *   <li>표면에 없는 tool 이름은 {@code result.isError} 가 아니라 JSON-RPC {@code -32602} 다</li>
 * </ol>
 *
 * <p>컨텍스트는 {@link McpServerSurfaceBoundaryTest} 와 같은 설정으로 띄워 캐시를 공유한다.
 *
 * Rule: AR-C14, MF-I3, MSF-DC1, MSF-DC2, MSF-I8, MSF-I12, MSF-IA1, MSF-ID1, MSF-ID3, MSF-ID4, MSF-T3
 */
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
class McpServerDataPlaneBoundaryTest {

    private static final String DATA = "/mcp/data";
    private static final String CUSTOMER_USER_ID = "data-customer";
    private static final String OTHER_CUSTOMER_USER_ID = "data-other-customer";
    private static final String UNIVERSE_CUSTOMER_USER_ID = "data-universe-customer";
    // 다른 test 가 쓰지 않는 Universe — Guardrail 정책은 Universe 마다 cache 되고, 읽지 못한 정책은 cache 되지 않는다.
    private static final long UNREADABLE_POLICY_UNIVERSE = 7_028_942L;

    private static final String INIT_BODY =
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}";
    private static final String TOOLS_LIST_BODY =
            "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\",\"params\":{}}";
    private static final String CALL_BODY =
            "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":"
                    + "{\"name\":\"ListDataEndpoints\",\"arguments\":{}}}";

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
    private McpOAuthTokens oauthTokens;

    @Autowired
    private TextStoreService textStoreService;

    @BeforeEach
    void seed() {
        when(signedKeyVerifier.verify(anyString())).thenReturn(true);
        apiKeyRepository.save(ApiKeyFixtures.createApiKey());
        userRepository.save(User.builder()
                .userId(CUSTOMER_USER_ID)
                .userPwd(UserFixtures.encodedPassword(passwordEncoder, USER_PASSWORD))
                .userNm("data customer")
                .build());
        userRepository.save(User.builder()
                .userId(OTHER_CUSTOMER_USER_ID)
                .userPwd(UserFixtures.encodedPassword(passwordEncoder, USER_PASSWORD))
                .userNm("other data customer")
                .build());
        User inUniverse = User.builder()
                .userId(UNIVERSE_CUSTOMER_USER_ID)
                .userPwd(UserFixtures.encodedPassword(passwordEncoder, USER_PASSWORD))
                .userNm("data customer in a Universe")
                .build();
        inUniverse.assignUniverse(UNREADABLE_POLICY_UNIVERSE);
        userRepository.save(inUniverse);
    }

    /** 인가 안내는 표면의 경로로 선다 — 401 이 가리키는 그 문서가 실제로 있어야 client 가 authorization server 를 찾는다. */
    @Test
    void theProtectedResourceDocumentStandsAtTheDataPath_andTheChallengePointsAtIt() throws Exception {
        mockMvc.perform(get("/.well-known/oauth-protected-resource/mcp/data"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resource").value(org.hamcrest.Matchers.endsWith("/mcp/data")))
                .andExpect(jsonPath("$.authorization_servers").isNotEmpty());
        mockMvc.perform(post(DATA).contentType(MediaType.APPLICATION_JSON).content(INIT_BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate",
                        org.hamcrest.Matchers.containsString("/.well-known/oauth-protected-resource/mcp/data")));
        mockMvc.perform(get("/.well-known/oauth-protected-resource/mcp/other")).andExpect(status().isNotFound());
    }

    /** 앞단 proxy 를 켜지 않은 배포 — 보안 설정은 이 경로를 열어 두지만(client 가 token 없이 부른다) 누구의 인증도 받지 않는다. */
    @Test
    void introspectionRefusesEveryoneWhileNoFrontResourceIsConfigured() throws Exception {
        mockMvc.perform(post("/oauth/introspect")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("token", "x"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("invalid_client"));
    }

    @Test
    void theAuthorizationServerAdvertisesNoIntrospectionWhileNoFrontResourceIsConfigured() throws Exception {
        mockMvc.perform(get("/.well-known/oauth-authorization-server"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.introspection_endpoint").doesNotExist())
                .andExpect(jsonPath("$.token_endpoint_auth_methods_supported[0]").value("none"));
    }

    @Test
    void initializeWithAPersonsToken_advertisesToolsAndPrompts() throws Exception {
        mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + tokenOf(CUSTOMER_USER_ID, McpSurface.DATA))
                        .content(INIT_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.serverInfo.name").value("quvi-data"))
                .andExpect(jsonPath("$.result.instructions").value(containsString("account `" + CUSTOMER_USER_ID + "`")))
                .andExpect(jsonPath("$.result.capabilities.tools").exists())
                .andExpect(jsonPath("$.result.capabilities.prompts").exists());
    }

    @Test
    void initializeWithoutATokenIsUnauthorized_andPointsAtTheAuthorizationServer() throws Exception {
        mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(INIT_BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate",
                        org.hamcrest.Matchers.containsString("resource_metadata=")));
    }

    /** 위임 헤더는 신원이 아니다 — api key 와 자칭 id 만으로는 이 표면이 열리지 않는다. */
    @Test
    void theDelegationHeaderIsNoIdentityHere() throws Exception {
        mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + API_KEY_VALUE)
                        .header("X-Quvi-User-Id", CUSTOMER_USER_ID)
                        .content(INIT_BODY))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void catalogIsTheDirectToolsWithoutTheDataAgent() throws Exception {
        String token = tokenOf(CUSTOMER_USER_ID, McpSurface.DATA);
        String session = initialize(token);
        String body = mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", session)
                        .header("Authorization", "Bearer " + token)
                        .content(TOOLS_LIST_BODY))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains("\"ListTables\"", "\"MakeDataResponse\"")
                .doesNotContain("\"AskData\"", "\"GetResultPage\"", "\"Nl2sql\"");
    }

    /**
     * 값을 채운 문장의 card — 도구 정의가 가리키는 자원을 같은 표면이 MCP Apps 의 형식으로 낸다. 가리키는 자원이 없으면 그리는
     * client 는 빈 칸을 보인다.
     */
    @Test
    void makeDataResponsePointsAtACardThisSurfaceServes() throws Exception {
        String token = tokenOf(CUSTOMER_USER_ID, McpSurface.DATA);
        String session = initialize(token);
        String tools = mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", session)
                        .header("Authorization", "Bearer " + token)
                        .content(TOOLS_LIST_BODY))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(tools).contains("\"MakeDataResponse\"", "\"resourceUri\":\"" + McpDataResponseTool.UI_URI + "\"");

        mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", session)
                        .header("Authorization", "Bearer " + token)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"resources/list\",\"params\":{}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.resources[0].uri").value(McpDataResponseTool.UI_URI))
                .andExpect(jsonPath("$.result.resources[0].mimeType").value(McpDataResponseTool.UI_MIME));
        mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", session)
                        .header("Authorization", "Bearer " + token)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"resources/read\",\"params\":{\"uri\":\""
                                + McpDataResponseTool.UI_URI + "\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.contents[0].mimeType").value(McpDataResponseTool.UI_MIME))
                .andExpect(jsonPath("$.result.contents[0].text")
                        .value(containsString("ui/notifications/tool-result")));
    }

    /** session 은 신원을 담지 않는다 — token 없는 호출은 session 이 살아 있어도 401 이다. */
    @Test
    void toolsCallWithoutATokenIsUnauthorized() throws Exception {
        String session = initialize(tokenOf(CUSTOMER_USER_ID, McpSurface.DATA));
        mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", session)
                        .content(CALL_BODY))
                .andExpect(status().isUnauthorized());
    }

    /** 등록되지 않은 사용자 — token 을 낼 수는 있어도(서명은 맞다) 들어오지 못한다. */
    @Test
    void anUnregisteredUserIsUnauthorizedEvenWithAToken() throws Exception {
        mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + tokenOf("nobody-registered", McpSurface.DATA))
                        .content(INIT_BODY))
                .andExpect(status().isUnauthorized());
    }

    /** token 은 이 서버 주소 몫이다 — 다른 서버를 가리키는 audience 의 token 으로는 서명이 맞아도 들어오지 못한다. */
    @Test
    void aTokenForAnotherResourceIsRefused() throws Exception {
        long now = oauthTokens.now();
        String foreign = oauthTokens.sign(McpOAuthTokens.Claims.access(CUSTOMER_USER_ID, "client",
                "https://other.example.com/mcp/data", null, null, UUID.randomUUID().toString(), now, now + 300));

        mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + foreign)
                        .content(INIT_BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", containsString("invalid_token")));
    }

    /** customer 가 통과한다 — 관리 평면의 admin floor 는 이 표면에 없다. */
    @Test
    void aRegisteredCustomerReachesADataTool() throws Exception {
        String token = tokenOf(CUSTOMER_USER_ID, McpSurface.DATA);
        String session = initialize(token);
        mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", session)
                        .header("Authorization", "Bearer " + token)
                        .content(CALL_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.content[0].text").exists());
    }

    /** 한 session 은 한 사람의 것이다 — 다른 사람의 token 은 같은 session 에서 거절된다. */
    @Test
    void aSessionServesOnlyThePersonWhoOpenedIt() throws Exception {
        String session = initialize(tokenOf(CUSTOMER_USER_ID, McpSurface.DATA));
        mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", session)
                        .header("Authorization", "Bearer " + tokenOf(OTHER_CUSTOMER_USER_ID, McpSurface.DATA))
                        .content(CALL_BODY))
                .andExpect(status().isUnauthorized());
    }

    /** 빠진 인자는 tool 실패다 — 요청은 200 이고 사유가 {@code isError} 결과에 실린다. */
    @Test
    void aMissingArgumentFailsTheCallNotTheRequest() throws Exception {
        String token = tokenOf(CUSTOMER_USER_ID, McpSurface.DATA);
        String session = initialize(token);
        mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", session)
                        .header("Authorization", "Bearer " + token)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\",\"params\":"
                                + "{\"name\":\"CreateDataEndpoint\",\"arguments\":{}}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(true))
                .andExpect(jsonPath("$.result.content[0].text").value(containsString("'question' is required")));
    }

    /**
     * tool 이 잡지 못한 실패도 tool 결과다 — 요청은 200 이고 {@code result.isError} 다. 저장된 Guardrail 정책을 읽지 못하면
     * tool 이 돌기 전에 예외가 난다: 인자가 틀린 호출인데도 tool 의 거절 문장이 아니라 일반 문장이 온다.
     */
    @Test
    void aFailureNoToolCaughtStillEndsAsAToolError() throws Exception {
        textStoreService.write(TextStoreEntityType.GUARDRAIL,
                GuardrailPolicyService.entityIdOf(UNREADABLE_POLICY_UNIVERSE), "body", "{not json");
        String token = tokenOf(UNIVERSE_CUSTOMER_USER_ID, McpSurface.DATA);
        String session = initialize(token);
        mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", session)
                        .header("Authorization", "Bearer " + token)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\",\"params\":"
                                + "{\"name\":\"CreateDataEndpoint\",\"arguments\":{}}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error").doesNotExist())
                .andExpect(jsonPath("$.result.isError").value(true))
                .andExpect(jsonPath("$.result.content[0].text").value(not(containsString("'question'"))))
                .andExpect(jsonPath("$.result.content[0].text").value(not(containsString("Guardrail"))));
    }

    /** 표면에 없는 tool 이름은 실행 실패가 아니라 프로토콜 오류다 — MCP 의 "Unknown tools". */
    @Test
    void anUnknownToolIsAProtocolErrorNotAToolResult() throws Exception {
        String token = tokenOf(CUSTOMER_USER_ID, McpSurface.DATA);
        String session = initialize(token);
        mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", session)
                        .header("Authorization", "Bearer " + token)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\",\"params\":"
                                + "{\"name\":\"NoSuchTool\",\"arguments\":{}}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error.code").value(-32602))
                .andExpect(jsonPath("$.error.message").value("Unknown tool: NoSuchTool"))
                .andExpect(jsonPath("$.result").doesNotExist());
    }

    /** 도구의 inputSchema 에 신원 인자가 없다 — 신원은 전송 계층에서만 온다. */
    @Test
    void noToolTakesAnIdentityArgument() throws Exception {
        String token = tokenOf(CUSTOMER_USER_ID, McpSurface.DATA);
        String session = initialize(token);
        String body = mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", session)
                        .header("Authorization", "Bearer " + token)
                        .content(TOOLS_LIST_BODY))
                .andReturn().getResponse().getContentAsString();
        assertThat(body.toLowerCase())
                .doesNotContain("\"userid\"").doesNotContain("\"user_id\"")
                .doesNotContain("\"sender\"").doesNotContain("\"email\"");
    }

    private String tokenOf(String userId, McpSurface surface) {
        return oauth.firstPartyAccess(userId, surface, null);
    }

    private String initialize(String token) throws Exception {
        return mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .content(INIT_BODY))
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader("Mcp-Session-Id");
    }
}
