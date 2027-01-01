package com.daquv.quvi.controller;

import com.daquv.quvi.fixture.AccountRows;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UserRoleRepository;
import org.springframework.data.domain.PageRequest;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.repository.AuditLogRepository;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.QuviApplication;
import com.daquv.quvi.config.bootstrap.SeedLoader;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.ApiKeyFixtures;
import com.daquv.quvi.fixture.McpPersonTokens;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.auth.SignedKeyVerifier;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.mcp.server.McpServerStreamStore;
import com.daquv.quvi.service.mcp.server.McpSessionStore;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthGrantStore;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
import com.daquv.quvi.service.sl.SlVersionService;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

import java.time.LocalDateTime;
import java.util.List;

import static com.daquv.quvi.fixture.TestConstants.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.daquv.quvi.fixture.TestDatabases;
import org.springframework.test.context.TestPropertySource;

/**
 * Purpose: boundary — the one door's JSON-RPC HTTP contract on {@code /mcp} (initialize contract · error and session
 * semantics), through the real filter chain and {@code McpServerController}:
 * <ol>
 *   <li>{@code initialize} with a person's access token → 200 + {@code Mcp-Session-Id} + result.protocolVersion ==
 *       2025-06-18, and the login is recorded; without a token, with a stopped account's token or with a token whose grant
 *       is gone → 401, and the blocked login is recorded under the person the token named</li>
 *   <li>a session id that is unknown → 404 (the client initializes again), whatever the method — {@code ping} and
 *       {@code notifications/initialized} included</li>
 *   <li>the protocol version is negotiated down to what the client asked when we can speak it, else ours; the
 *       {@code MCP-Protocol-Version} header is a 400 when unknown, passes when absent, and is not checked on
 *       {@code initialize}</li>
 *   <li>{@code GET} → the server-to-client SSE stream (a token and a known session are needed)</li>
 *   <li>{@code ping} advances the session clock — the idle-stream reclaim reads it, so a waiting healthy client would be
 *       collected as a zombie</li>
 *   <li>identity is the token of each request: a session id alone gives none, for {@code ping}, {@code notifications/initialized}
 *       and the Skills extension methods as for any other; a grant revoked after the session opened ends it at the next
 *       call even when the version header is wrong</li>
 * </ol>
 *
 * Rule: AR-A1, AR-C16, AR-I3, AR-I4a, AR-I24, MSF-A2, MSF-C1, MSF-C2, MSF-C5, MSF-C6, MSF-I8, MSF-I9, MSF-I12, MSF-IA1, MSF-T1, MSF-T3, MSF-T4, MSF-T6, SS-I3
 */
@SpringBootTest(
        classes = {QuviApplication.class, McpServerBoundaryTest.DisableWebSocketConfig.class},
        properties = {
                "quvi.mcp-server.enabled=true",
                // 수신 스트림은 default off 다 — 이 컨텍스트가 잠그는 GET 계약을 보려면 켜야 한다.
                // 이 컨텍스트를 나눠 쓰는 클래스가 모두 같은 목록을 든다(SpringContextBudgetTest) — 함께 움직인다.
                "quvi.mcp-server.stream-enabled=true",
                "quvi.mcp-event.enabled=true",
                // 실패한 로그인 수는 컨텍스트에 사는 메모리라 rollback 되지 않는다 — 이 컨텍스트의 클래스들이 같은 id 로
                // 틀린 passcode 를 보내므로, 켜 두면 실행 순서에 따라 testuser 가 멈춰 맞는 호출이 401 이 된다.
                // 한도 자체는 LoginAttemptGuardTest·SecondFactorServiceIntegrationTest 가 잠근다.
                "quvi.auth.login-pause.max-failures=0",
                "spring.main.allow-bean-definition-overriding=true"
        }
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ResourceLock("h2-mcp-server-boundary")
@Transactional
@TestPropertySource(properties = TestDatabases.OWN + "mcp-server-boundary" + TestDatabases.OPTIONS)
class McpServerBoundaryTest {

    private static final String ENDPOINT = "/mcp";
    private static final String UNIVERSE_USER_ID = "boundary-universe-operator";
    private static final String STOPPED_USER_ID = "boundary-stopped";
    // 다른 test 가 쓰지 않는 Universe — 이 운영자의 main 에만 표준 context 가 선다
    private static final long CATALOG_UNIVERSE = 7_202_608L;
    private static final String INIT_BODY =
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}";
    private static final String TOOLS_LIST_BODY =
            "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\",\"params\":{}}";
    private static final String PING_BODY =
            "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"ping\"}";
    private static final String INITIALIZED_BODY =
            "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}";
    private static final String RESOURCES_LIST_BODY =
            "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"resources/list\",\"params\":{}}";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRoleRepository userRoleRepository;

    @MockBean
    private SignedKeyVerifier signedKeyVerifier;

    @Autowired
    private ApiKeyRepository apiKeyRepository;

    @Autowired
    private McpServerStreamStore streamStore;

    @Autowired
    private McpSessionStore sessionStore;

    @Autowired
    private McpOAuthServer oauth;

    @Autowired
    private McpOAuthGrantStore grants;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private SlVersionService slVersionService;

    @Autowired
    private SeedLoader seedLoader;

    @BeforeEach
    void seed() {
        // 살아 있는 API key 도 MCP 경로에서는 신원을 세우지 못한다 — 그 사실을 보려면 key 가 있어야 한다.
        when(signedKeyVerifier.verify(anyString())).thenReturn(true);
        apiKeyRepository.save(ApiKeyFixtures.createApiKey());
        userRepository.save(User.builder()
                .userId(USER_ID)
                .userPwd(UserFixtures.encodedPassword(passwordEncoder, USER_PASSWORD)) // 저장은 인코딩본, 검증은 raw 매치
                .userNm(USER_NAME)
                .build());
        UserFixtures.grant(userRoleRepository, USER_ID, UserFixtures.OPERATOR_ROLES);
    }

    @Test
    void initialize_withAPersonsToken_issuesSessionAndAdvertisesProtocol() throws Exception {
        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token(USER_ID))
                        .content(INIT_BODY))
                .andExpect(status().isOk())
                .andExpect(header().exists("Mcp-Session-Id"))
                .andExpect(jsonPath("$.result.protocolVersion").value("2025-06-18"))
                .andExpect(jsonPath("$.result.serverInfo.name").value(McpSurface.ONE.getServerName()))
                // initialize 응답은 표준 field 만 싣는다. branch pin 을 알리던 비표준 quviContext 는
                // 제거됐다: MCP client 는 initialize result 를 모델에게 보여주지 않아
                // 아무도 읽지 않는 필드였다. branch 창구는 사람이 치는 branch prompt 다.
                .andExpect(jsonPath("$.result.quviContext").doesNotExist())
                // 표준 field 중 instructions 만은 client 가 모델에게 보여준다 — 도구를 미뤄 두는 client 는
                // 서버 이름과 이것만 보고 이 표면을 펼칠지 정한다.
                .andExpect(jsonPath("$.result.instructions").isNotEmpty())
                // 쓰기 전에 맞는 계정인지 볼 곳이 이것뿐이라 앉은 계정을 싣는다.
                .andExpect(jsonPath("$.result.instructions").value(containsString("account `" + USER_ID + "`")))
                // prompts 광고 — 이게 있어야 client 가 prompts/list 를 물어 /mcp__quvi-data__branch 를
                // 슬래시 커맨드로 노출한다.
                .andExpect(jsonPath("$.result.capabilities.tools").exists())
                .andExpect(jsonPath("$.result.capabilities.prompts").exists());

        assertLastLogin(USER_ID, true);
    }

    @Test
    void initialize_withoutAToken_isUnauthorizedAndPointsAtTheAuthorizationServer() throws Exception {
        // api key 와 자칭 id 만으로는 신원이 서지 않는다 — session id 도 마찬가지다.
        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + API_KEY_VALUE)
                        .header("X-Quvi-User-Id", USER_ID)
                        .content(INIT_BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist("Mcp-Session-Id"))
                .andExpect(header().string("WWW-Authenticate", containsString("resource_metadata=")));
    }

    /** 문이 막은 login 은 token 이 댄 그 사람 이름으로 남는다 — 같은 거절이 어느 계정에나 같은 말로 나가므로 사유는 사람이 읽을 감사 줄에만 있다. */
    @Test
    void initialize_withAStoppedAccountsToken_isUnauthorizedAndRecordedAsABlockedLoginUnderThatPerson() throws Exception {
        userRepository.save(User.builder().userId(STOPPED_USER_ID).userNm(STOPPED_USER_ID).build());
        String token = token(STOPPED_USER_ID);
        AccountRows.revokeAt(userRepository.findLive(STOPPED_USER_ID).orElseThrow(), LocalDateTime.now());

        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .content(INIT_BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist("Mcp-Session-Id"))
                .andExpect(jsonPath("$.error.message").value("authentication required"));

        assertLastLogin(STOPPED_USER_ID, false);
        assertThat(lastLogin(STOPPED_USER_ID).getReason()).isEqualTo("account unavailable");
    }

    @Test
    void initialize_withATokenWhoseGrantWasRevoked_isUnauthorized() throws Exception {
        String token = token(USER_ID);
        grants.revokeAllFor(USER_ID);

        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .content(INIT_BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", containsString("invalid_token")));
    }

    private void assertLastLogin(String userId, boolean allowed) {
        AuditLog last = lastLogin(userId);
        assertThat(last.getAction()).isEqualTo(AuditLogService.ACTION_LOGIN);
        assertThat(last.getTarget()).isEqualTo(AuditLogService.MEANS_MCP);
        assertThat(last.isAllowed()).isEqualTo(allowed);
    }

    private AuditLog lastLogin(String userId) {
        return auditLogRepository.findByActorOrderByLoggedAtDescAuditLogIdDesc(userId, PageRequest.of(0, 1))
                .getContent().get(0);
    }

    @Test
    void sessionScopedCall_unknownSession_notFound() throws Exception {
        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", "does-not-exist")
                        .header("Authorization", "Bearer " + token(USER_ID))
                        .content(TOOLS_LIST_BODY))
                .andExpect(status().isNotFound());
    }

    /**
     * invariant — 미상·만료 session 을 실은 {@code ping}·{@code notifications/initialized} 도 404 다. 유휴 중 ping 만 보내는
     * client 가 성공을 받으면 죽은 session 을 산 것으로 믿고 다음 실제 호출에서야 재-initialize 한다.
     */
    @Test
    void pingAndInitializedNotification_withAnUnknownSession_areNotFound() throws Exception {
        String token = token(USER_ID);
        for (String body : List.of(PING_BODY, INITIALIZED_BODY)) {
            mockMvc.perform(post(ENDPOINT)
                            .contentType(MediaType.APPLICATION_JSON)
                            .header("Mcp-Session-Id", "does-not-exist")
                            .header("Authorization", "Bearer " + token)
                            .content(body))
                    .andExpect(status().isNotFound());
        }
    }

    // ── Phase 2: tools/list · tools/call ─────────────────────────────────────

    /**
     * 이 fixture 의 운영자에겐 Universe 가 없어 카탈로그를 조립할 수 없다. 빈 목록으로 답하면 client 는 "연결됨·도구 0개" 만
     * 보므로, 이유를 실은 JSON-RPC error 여야 한다.
     */
    @Test
    void toolsList_thatCannotBeAssembled_isAnErrorWithTheReason() throws Exception {
        String token = token(USER_ID);
        String sessionId = initializeAndGetSession(token);
        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", sessionId)
                        .header("Authorization", "Bearer " + token)
                        .content(TOOLS_LIST_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").doesNotExist())
                .andExpect(jsonPath("$.error.code").value(McpServer.ERR_INTERNAL))
                .andExpect(jsonPath("$.error.message").value(containsString("Universe")))
                .andExpect(jsonPath("$.error.data.errorId").isNotEmpty());
    }

    /**
     * 카탈로그를 조립할 수 있는 운영자(Universe 에 앉고 그 main 에 표준 context 가 있다)가 client 로서 받는 문 하나의
     * {@code tools/list} — 데이터 도구와 operator tools 가 한 목록에 서고, branch 관리 tool 은 없다. branch 는 agent 가 아니라
     * 사람이 다루는 축이라 사람용 창구는 branch prompt 다.
     */
    @Test
    void toolsList_ofAnOperatorInAUniverse_carriesBothHalvesAndNoBranchManagementTools() throws Exception {
        String token = token(seatUniverseOperator());
        String sessionId = initializeAndGetSession(token);
        String body = mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", sessionId)
                        .header("Authorization", "Bearer " + token)
                        .content(TOOLS_LIST_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error").doesNotExist())
                .andExpect(jsonPath("$.result.tools").isArray())
                .andExpect(jsonPath("$.result.tools").isNotEmpty())
                .andReturn().getResponse().getContentAsString();

        List<String> names = JsonPath.read(body, "$.result.tools[*].name");
        assertThat(names).contains("ExecuteSql", "ListTables", "EditIssues").doesNotContain("AskData", "getBranch", "useBranch");
    }

    private String seatUniverseOperator() {
        User operator = User.builder()
                .userId(UNIVERSE_USER_ID)
                .userPwd(UserFixtures.encodedPassword(passwordEncoder, USER_PASSWORD))
                .userNm("boundary universe operator")
                .build();
        operator.assignUniverse(CATALOG_UNIVERSE);
        userRepository.save(operator);
        UserFixtures.grant(userRoleRepository, UNIVERSE_USER_ID, UserFixtures.OPERATOR_ROLES);
        seedLoader.seedInto(slVersionService.createVersionForUniverse(CATALOG_UNIVERSE, "init").getVersionId());
        return UNIVERSE_USER_ID;
    }

    // ── prompts (사람용 슬래시 커맨드) ────────────────────────────────────────

    @Test
    void promptsList_exposesBranchCommand() throws Exception {
        // client 는 이 목록을 /mcp__quvi-data__branch 슬래시 커맨드로 노출한다.
        String token = token(USER_ID);
        String sessionId = initializeAndGetSession(token);
        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", sessionId)
                        .header("Authorization", "Bearer " + token)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"prompts/list\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.prompts[0].name").value("branch"));
    }

    @Test
    void promptsGet_unknownName_invalidParams() throws Exception {
        String token = token(USER_ID);
        String sessionId = initializeAndGetSession(token);
        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", sessionId)
                        .header("Authorization", "Bearer " + token)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"prompts/get\",\"params\":"
                                + "{\"name\":\"resume\",\"arguments\":{}}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error.code").value(-32602));
    }

    @Test
    void promptsGet_branch_returnsMessages() throws Exception {
        // 이 fixture 는 Universe 미시드라 "설정 없음" 안내가 나오지만, 메시지 봉투 계약은 같다.
        String token = token(USER_ID);
        String sessionId = initializeAndGetSession(token);
        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", sessionId)
                        .header("Authorization", "Bearer " + token)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":10,\"method\":\"prompts/get\",\"params\":"
                                + "{\"name\":\"branch\",\"arguments\":{}}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.messages[0].role").value("user"))
                .andExpect(jsonPath("$.result.messages[0].content.type").value("text"));
    }

    @Test
    void toolsCall_getLog_enabled_notPhaseGated() throws Exception {
        // Phase 5: getLog 는 이제 ENABLED_TOOLS 편입(게이트 아님). 이 fixture 엔 Universe/SL 미시드라
        // tool 표면 조립에서 isError 지만, 사유가 phase 게이트("not enabled")가 아님을 잠근다 — 즉
        // 게이트 통과. (handler 본체 실행은 Universe + SL 시드 필요 — boundary 범위 밖.)
        String body = callTool("getLog", "{}", 4)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.content").isArray())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("not enabled");
    }

    /** 표면에 없는 tool 이름은 실행 실패가 아니라 프로토콜 오류다 — MCP 의 "Unknown tools". */
    @Test
    void toolsCall_unknownTool_invalidParams() throws Exception {
        callTool("noSuchTool", "{}", 11)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error.code").value(-32602))
                .andExpect(jsonPath("$.error.message").value("Unknown tool: noSuchTool"))
                .andExpect(jsonPath("$.result").doesNotExist());
    }

    @Test
    void toolsCall_getWorkflowTrace_enabled_notPhaseGated() throws Exception {
        // Phase 5: getWorkflowTrace 도 ENABLED_TOOLS 편입(게이트 아님). 이 fixture 엔 Universe/SL
        // 미시드라 tool 표면 조립(buildConfiguration 의 main version resolve)에서 isError 지만, 사유가
        // phase 게이트("not enabled")가 아님을 잠근다. (handler 본체 실행은 Universe + SL 시드 필요 —
        // boundary 범위 밖. read/write tool 테스트와 동일 convention.)
        String body = callTool("getWorkflowTrace", "{}", 7)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.content").isArray())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("not enabled");
    }

    @Test
    void toolsCall_runTest_enabled_notPhaseGated() throws Exception {
        // Phase 5: runTest 는 이제 ENABLED_TOOLS 편입(게이트 아님). runTest 는 대상 branch 가 필요해
        // read-path versionId resolve 를 거치는데, 이 fixture 엔 Universe 미시드라 그 단계에서
        // isError("Universe 가 설정되지 않아...")로 멈춘다 — 하지만 사유가 phase 게이트("not enabled")가 아님을 잠근다.
        // (handler 본체 실행·userId 배선은 Universe + SL 시드가 필요해 boundary 범위 밖 — 실 컨테이너
        // 통합/기존 operator tools 단위 테스트 소관.)
        String body = callTool("runTest", "{}", 8)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.content").isArray())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("not enabled");
    }

    @Test
    void toolsCall_writeOnAMainPinWithNoMainToForkFrom_isRefusedAndLeavesNoBranch() throws Exception {
        // write 는 phase 게이트("not enabled") 없이 dispatch 된다. 이 fixture 엔 Universe 가 없어 main pin 의 write 가 fork 할
        // main 을 찾지 못한다 — 그때 write 는 main 에 떨어지지 않고 main 을 사유로 거절되며, 만든 branch 가 없으니 싣지도 않는다.
        String body = callTool("editExpression", "{\"expr\":\"x\"}", 6)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(true))
                .andExpect(jsonPath("$.result.content.length()").value(1))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains("main version").doesNotContain("not enabled");
    }

    @Test
    void toolsCall_readTool_returnsToolResultEnvelope() throws Exception {
        // dispatch 배선 검증 — semantic layer 미시드라 handler 가 isError 를 낼 수 있으나 HTTP 는 200,
        // MCP tool-result envelope(content[])를 돌려줘야 한다(5xx 아님).
        callTool("ListTables", "{}", 5)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.content").isArray());
    }

    @Test
    void initialize_negotiatesDownToTheVersionTheClientAsked() throws Exception {
        // client 가 우리도 말할 수 있는 옛 version 을 부르면 그 version 으로 합의한다 — 자기 상수를 무조건
        // 되돌려주면 client 는 합의됐다고 믿고 서로 못 알아듣는 말을 한다.
        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token(USER_ID))
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\","
                                + "\"params\":{\"protocolVersion\":\"2025-03-26\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.protocolVersion").value("2025-03-26"));
    }

    @Test
    void initialize_fallsBackToOwnVersionWhenClientAsksForOneWeCannotSpeak() throws Exception {
        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token(USER_ID))
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\","
                                + "\"params\":{\"protocolVersion\":\"1999-01-01\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.protocolVersion").value("2025-06-18"));
    }

    @Test
    void initialize_ignoresProtocolVersionHeader_becauseNegotiationHappensHere() throws Exception {
        // 헤더 규약은 "initialize 이후 모든 요청"의 것이다. initialize 에까지 게이트를 걸면 자기 version 을
        // 실어 보내는 client 가 협상 코드에 닿지도 못하고 400 을 받아, 위 폴백이 무력화된다.
        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token(USER_ID))
                        .header("MCP-Protocol-Version", "2099-01-01")
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\","
                                + "\"params\":{\"protocolVersion\":\"2099-01-01\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.protocolVersion").value("2025-06-18"));
    }

    @Test
    void unsupportedProtocolVersionHeader_isRejected() throws Exception {
        String token = token(USER_ID);
        String sessionId = initializeAndGetSession(token);
        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", sessionId)
                        .header("Authorization", "Bearer " + token)
                        .header("MCP-Protocol-Version", "1999-01-01")
                        .content(TOOLS_LIST_BODY))
                .andExpect(status().isBadRequest())
                // session 없는 revision 이 정한 거절 — supported 를 보고 겸용 client 가 맞는 version 으로 다시 보낸다.
                .andExpect(jsonPath("$.error.code").value(-32022))
                .andExpect(jsonPath("$.error.data.supported").isArray());
    }

    /** invariant — 미상 session 은 version 헤더가 틀려도 404 다: client 가 재-initialize 로 가야 version 도 다시 정한다. */
    @Test
    void unknownSession_isNotFoundEvenWhenTheProtocolVersionIsUnsupported() throws Exception {
        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", "does-not-exist")
                        .header("Authorization", "Bearer " + token(USER_ID))
                        .header("MCP-Protocol-Version", "1999-01-01")
                        .content(TOOLS_LIST_BODY))
                .andExpect(status().isNotFound());
    }

    /** invariant — 권한을 거둔 token 의 session 은 version 헤더가 틀려도 401 이다: 재-initialize 를 강제하는 거절이 먼저다. */
    @Test
    void aRevokedGrant_isUnauthorizedEvenWhenTheProtocolVersionIsUnsupported() throws Exception {
        String token = token(USER_ID);
        String sessionId = initializeAndGetSession(token);
        grants.revokeAllFor(USER_ID);

        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", sessionId)
                        .header("Authorization", "Bearer " + token)
                        .header("MCP-Protocol-Version", "1999-01-01")
                        .content(TOOLS_LIST_BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", containsString("resource_metadata=")));
    }

    @Test
    void absentProtocolVersionHeader_isAccepted() throws Exception {
        // 헤더 자체가 2025-06-18 도입이라, 안 보내는 옛 version client 를 끊으면 안 된다.
        String token = token(USER_ID);
        String sessionId = initializeAndGetSession(token);
        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", sessionId)
                        .header("Authorization", "Bearer " + token)
                        .content(TOOLS_LIST_BODY))
                .andExpect(status().isOk());
    }

    @Test
    void getStream_withoutSession_is404SoClientReinitializes() throws Exception {
        // client 는 이 요청에 text/event-stream 만 accept 한다 — 실패 응답에 JSON body 를 실으면
        // content negotiation 이 깨져 406 이 나가고, 재-initialize 를 유도하는 404 가 가려진다.
        mockMvc.perform(get(ENDPOINT)
                        .header("Authorization", "Bearer " + token(USER_ID))
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isNotFound());
    }

    @Test
    void getStream_withoutAToken_is401EvenWithALiveSession() throws Exception {
        String sessionId = initializeAndGetSession(token(USER_ID));
        mockMvc.perform(get(ENDPOINT)
                        .header("Mcp-Session-Id", sessionId)
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists("WWW-Authenticate"));
        assertThat(streamStore.activeCount()).isZero();
    }

    @Test
    void getStream_withSession_opensEventStream() throws Exception {
        // 405 가 아니라 스트림을 연다 — transport 의 서버→클라이언트 절반이 존재한다는 계약.
        // 응답 헤더는 async dispatch 이후에야 확정되므로 여기서 보는 것은 "스트리밍이 시작됐다" 하나다.
        // session 이 없거나 경로가 없으면 각각 404/405 로 끝나 async 자체가 시작되지 않는다.
        String token = token(USER_ID);
        String sessionId = initializeAndGetSession(token);
        mockMvc.perform(get(ENDPOINT)
                        .header("Mcp-Session-Id", sessionId)
                        .header("Authorization", "Bearer " + token)
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted());
        // 헤더의 이름은 서명된 이름이고 스트림은 session id 로 선다 — 이름으로 닫으면 스트림이 남아 다른 테스트의 writer 수를 바꾼다.
        streamStore.close(sessionStore.peek(sessionId).orElseThrow().getSessionId());
        assertThat(streamStore.activeCount()).isZero();
    }

    @Test
    void ping_touchesTheSession_soAnIdleClientIsNotMistakenForAZombie() throws Exception {
        // 유휴 스트림 회수가 보는 시계가 lastAccessMs 하나뿐이라, ping 이 그것을 안 돌리면 ping 만
        // 보내며 대기하는 정상 client 가 좀비로 걷힌다 — 걷히면 다시 열므로 2026-09-16 의 재연결
        // 루프가 이름만 바꿔 돌아온다. ping 은 MCP client 가 유휴일 때 보내는 바로 그 요청이다.
        String token = token(USER_ID);
        String sessionId = initializeAndGetSession(token);
        long before = sessionStore.peek(sessionId).orElseThrow().getLastAccessMs();

        Thread.sleep(10); // 밀리초 해상도의 시계가 실제로 움직이도록
        mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", sessionId)
                        .header("Authorization", "Bearer " + token)
                        .content(PING_BODY))
                .andExpect(status().isOk());

        assertThat(sessionStore.peek(sessionId).orElseThrow().getLastAccessMs()).isGreaterThan(before);
    }

    // ── 신원은 매 요청의 token ────────────────────────────────────────────────

    /**
     * invariant — 한 번 연 session 은 호출마다 token 을 다시 잰다. session id 만으로 신원이 서지 않고, 시계를 돌리는
     * {@code ping}·{@code notifications/initialized} 와 Skills 확장 method 도 예외가 아니다 — 아니면 거둔·만료된 token 의 session 을
     * ping 만으로 살려 두고 custom skill 을 계속 읽는다.
     */
    @Test
    void aSessionIdWithoutTheTokenIsUnauthorized_forEveryMethod() throws Exception {
        String sessionId = initializeAndGetSession(token(USER_ID));

        for (String body : new String[]{TOOLS_LIST_BODY, PING_BODY, INITIALIZED_BODY, RESOURCES_LIST_BODY}) {
            mockMvc.perform(post(ENDPOINT)
                            .contentType(MediaType.APPLICATION_JSON)
                            .header("Mcp-Session-Id", sessionId)
                            .content(body))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().exists("WWW-Authenticate"));
        }
    }

    /** invariant — 사람이 내준 권한을 거두면 열린 session 의 다음 호출부터 401 이다 — client 는 다시 동의하러 간다. */
    @Test
    void aRevokedGrantEndsTheOpenSessionOnItsNextCall() throws Exception {
        String token = token(USER_ID);
        String sessionId = initializeAndGetSession(token);
        grants.revokeAllFor(USER_ID);

        for (String body : new String[]{TOOLS_LIST_BODY, PING_BODY, RESOURCES_LIST_BODY}) {
            mockMvc.perform(post(ENDPOINT)
                            .contentType(MediaType.APPLICATION_JSON)
                            .header("Mcp-Session-Id", sessionId)
                            .header("Authorization", "Bearer " + token)
                            .content(body))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string("WWW-Authenticate", containsString("invalid_token")));
        }
    }

    /** invariant — token 으로 연 session 은 그 token 으로 다음 호출을 이어 간다: 재확인이 정상 호출을 거절하면 연결이 서지 못한다. */
    @Test
    void aTokenOpenedSessionServesItsLaterCalls() throws Exception {
        String token = token(USER_ID);
        String sessionId = initializeAndGetSession(token);

        for (String body : new String[]{PING_BODY, PING_BODY.replace("ping", "prompts/list"), INITIALIZED_BODY}) {
            mockMvc.perform(post(ENDPOINT)
                            .contentType(MediaType.APPLICATION_JSON)
                            .header("Mcp-Session-Id", sessionId)
                            .header("Authorization", "Bearer " + token)
                            .content(body))
                    .andExpect(status().is2xxSuccessful());
        }
    }

    private String token(String userId) {
        return McpPersonTokens.of(oauth, userId);
    }

    private org.springframework.test.web.servlet.ResultActions callTool(String name, String arguments, int id)
            throws Exception {
        String token = token(USER_ID);
        String sessionId = initializeAndGetSession(token);
        return mockMvc.perform(post(ENDPOINT)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Mcp-Session-Id", sessionId)
                .header("Authorization", "Bearer " + token)
                .content("{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"method\":\"tools/call\",\"params\":"
                        + "{\"name\":\"" + name + "\",\"arguments\":" + arguments + "}}"));
    }

    private String initializeAndGetSession(String token) throws Exception {
        return mockMvc.perform(post(ENDPOINT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .content(INIT_BODY))
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader("Mcp-Session-Id");
    }

    /**
     * MockMvc 환경엔 실제 서블릿 컨테이너가 없어 WebSocketConfig 의
     * {@code ServletServerContainerFactoryBean.afterPropertiesSet()} 가 실패한다.
     * 같은 이름의 no-op 빈으로 override (AdminCurationScopeAuthzTest 동일 패턴).
     */
    @TestConfiguration
    static class DisableWebSocketConfig {
        @Bean
        @Primary
        public ServletServerContainerFactoryBean createWebSocketContainer() {
            return new ServletServerContainerFactoryBean() {
                @Override
                public void afterPropertiesSet() {
                    // no-op
                }
            };
        }
    }
}
