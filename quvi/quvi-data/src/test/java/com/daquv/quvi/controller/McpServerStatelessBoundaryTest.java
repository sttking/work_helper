package com.daquv.quvi.controller;

import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.QuviApplication;
import com.daquv.quvi.config.bootstrap.SeedLoader;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.ApiKeyFixtures;
import com.daquv.quvi.fixture.McpPersonTokens;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.repository.ApiKeyRepository;
import com.daquv.quvi.repository.AuditLogRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.auth.SignedKeyVerifier;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService;
import com.daquv.quvi.service.guardrail.GuardrailRule;
import com.daquv.quvi.service.issue.IssueService;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthTokens;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.daquv.quvi.fixture.TestConstants.API_KEY_VALUE;
import static com.daquv.quvi.fixture.TestConstants.USER_ID;
import static com.daquv.quvi.fixture.TestConstants.USER_NAME;
import static com.daquv.quvi.fixture.TestConstants.USER_PASSWORD;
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
 * Purpose: boundary — 같은 endpoint 가 session 없는 revision(2026-07-28)의 요청을 그 revision 의 wire 로 받는다:
 * <ol>
 *   <li>{@code initialize} 없이 첫 요청이 바로 답을 받고, {@code Mcp-Session-Id} 는 내주지 않는다</li>
 *   <li>결과에 {@code resultType}·{@code serverInfo}, 목록이면 사람마다 다른 cache 힌트({@code private})가 붙는다</li>
 *   <li>{@code server/discover} 가 두 갈래의 version 과 표면의 capabilities 를 알린다</li>
 *   <li>신원은 매 요청의 access token 하나다 — 남아 있는 session id 도, api key 에 실은 위임 헤더도 신원이 아니고, 401 이
 *       authorization server 를 가리킨다. 문 전체를 막는 바닥은 없다 — 운영 역할이 없는 사람은 들어오되 데이터 도구만 받는다</li>
 *   <li>헤더와 body 가 어긋나면 {@code -32020}, 모르는 version 은 {@code -32022}+{@code supported} 로 400 — 겸용 client 가
 *       {@code initialize} 로 물러나지 않고 고쳐 보낼 수 있는 답이다</li>
 *   <li>이 revision 에 없는 method 는 404 {@code -32601}, GET 스트림은 405</li>
 *   <li>데이터 표면(chat 의 Orchestrator)도 같다 — token 없으면 401 이 authorization server 를 가리킨다</li>
 *   <li>사람에게 묻는 결과는 {@code input_required} 그대로 나가고, 사람의 답과 {@code requestState} 를 실은 다시 보낸 호출이
 *       카드의 길로 끝나 {@code complete} 를 받는다. 다시 보낸 호출도 다른 tools/call 처럼 Guardrail 을 지난다 — 그새 세운 Block 이
 *       막고, Mask 된 물음은 가려진 인자로 끝난다. 그새 숨긴 도구는 첫 호출처럼 거절하고, 그 길의 어떤 실패도 isError 로 끝난다</li>
 *   <li>session revision 의 version 을 {@code _meta} 에 실은 호출은 이 revision 이 아니다 — 사람에게 묻지 못하니 아무것도
 *       쓰지 않았다는 말을 받는다</li>
 *   <li>access token 으로 선 호출이 남긴 Audit Log 줄은 그 token 의 jti 를 Token ID 로, 호출자가 보낸 {@code X-Request-Id} 를
 *       요청 ID 로 든다</li>
 *   <li>agent 가 연 Question 의 여는 줄은 호출이 밝힌 그 agent 의 turn 을 가리킨다. turn 을 밝히지 않은 client 의 것은 연 쪽만 든다</li>
 * </ol>
 *
 * <p>컨텍스트는 {@link McpServerBoundaryTest} 와 같은 설정으로 띄워 캐시를 공유한다 — 설정·mock 을 바꾸면 변종이 는다.
 *
 * Rule: AU-C7, AU-I2, AU-I3, GR-I3, MSF-C2, MSF-C8, MSF-ID13, MSF-I11, MSF-I13, MSF-T3, MSF-T4, MSF-T7, SUR-C3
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
class McpServerStatelessBoundaryTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final String DOOR = "/mcp";
    private static final String DATA = "/mcp/data";
    private static final String VERSION = "2026-07-28";
    private static final String SKILLS_EXTENSION = "io.modelcontextprotocol/skills";
    private static final String CUSTOMER_USER_ID = "stateless-customer";
    private static final String DECIDER_USER_ID = "stateless-decider";
    // 다른 test 가 쓰지 않는 Universe — 이 사람의 Issue 초안만 선다
    private static final long DECIDER_UNIVERSE = 7_202_607L;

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

    @Autowired
    private McpOAuthTokens oauthTokens;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private SlVersionService slVersionService;

    @Autowired
    private SeedLoader seedLoader;

    @Autowired
    private GuardrailPolicyService guardrailPolicy;

    @Autowired
    private ToolPolicyService toolPolicyService;

    @Autowired
    private TextStoreService textStoreService;

    @Autowired
    private IssueService issueService;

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
        userRepository.save(User.builder()
                .userId(CUSTOMER_USER_ID)
                .userPwd(UserFixtures.encodedPassword(passwordEncoder, USER_PASSWORD))
                .userNm("stateless customer")
                .build());
    }

    // 이 revision 에서 사람에게 묻는 길은 이 결과 하나다 — complete 로 덮이면 client 는 묻지 않고 끝난 것으로 읽는다.
    @Test
    void aPersonDecisionLeavesAsInputRequiredAndItsRetryCompletes() throws Exception {
        seatDecider();
        String call = createIssue("Revenue total is off");
        String requestState = ask(call);

        retry(call, requestState)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.resultType").value("complete"))
                .andExpect(jsonPath("$.result.isError").value(false))
                .andExpect(jsonPath("$.result.content[0].text").value(containsString("\"decision\":\"create\"")))
                .andExpect(jsonPath("$.result.content[0].text").value(containsString("Revenue total is off")));
    }

    // session revision 의 version 을 _meta 에 실은 호출도 session revision 이다 — 그 갈래에서 사람에게 묻는 길을 비켜 가면 카드의
    // agent 용 말("운영자가 누를 것")이 그대로 나가고, 아무것도 쓰지 않았다는 말이 빠진다.
    @Test
    void aSessionRevisionCallThatNamesItsVersionInMetaSaysNothingWasWritten() throws Exception {
        seatDecider();
        String token = McpPersonTokens.of(oauth, DECIDER_USER_ID);
        String sessionId = mockMvc.perform(post(DOOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader("Mcp-Session-Id");

        mockMvc.perform(post(DOOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .header("Mcp-Session-Id", sessionId)
                        .header("MCP-Protocol-Version", "2025-06-18")
                        .content("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{"
                                + createIssue("Revenue total is off") + ",\"_meta\":{"
                                + "\"io.modelcontextprotocol/protocolVersion\":\"2025-06-18\","
                                + "\"io.modelcontextprotocol/clientCapabilities\":{\"elicitation\":{\"form\":{}}}}}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.resultType").doesNotExist())
                .andExpect(jsonPath("$.result.content[0].text").value(not(containsString("\"message\""))))
                .andExpect(jsonPath("$.result.content[-1].text").value(containsString("Nothing was written")));
    }

    // 쓰기는 다시 보낸 호출에서 일어난다 — 그 호출이 Guardrail 을 비켜 가면 물은 뒤 세운 Block 규칙이 그 쓰기를 막지 못한다.
    @Test
    void aBlockRuleSetAfterTheQuestionRefusesTheRetry() throws Exception {
        seatDecider();
        String call = createIssue("Revenue total is off");
        String requestState = ask(call);
        enforce("retry-block", GuardrailRule.Action.BLOCK, GuardrailRule.Detector.DENY_PATTERN, List.of("Revenue"));

        retry(call, requestState)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(true))
                .andExpect(jsonPath("$.result.content[0].text").value(containsString("Guardrail")))
                .andExpect(jsonPath("$.result.content[0].text").value(
                        not(containsString("\"decision\""))));
    }

    // 쓰기는 다시 보낸 호출에서 일어난다 — 카드의 길은 dispatcher 를 지나지 않아, 묻는 사이 숨긴 도구가 사람의 답으로 쓰게 된다.
    @Test
    void aToolHiddenAfterTheQuestionIsRefusedOnTheRetry() throws Exception {
        seatDecider();
        String call = createIssue("Revenue total is off");
        String requestState = ask(call);
        toolPolicyService.put("quvi" + ToolPolicyService.SURFACE_SEPARATOR + "EditIssues",
                new ToolPolicyService.Policy(List.of(), List.of(), List.of(), null, true));

        retry(call, requestState)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(true))
                .andExpect(jsonPath("$.result.content[0].text").value(containsString("EditIssues")))
                .andExpect(jsonPath("$.result.content[0].text").value(
                        not(containsString("\"decision\""))));
    }

    // 다시 보낸 호출은 toolsCall 을 지나지 않는다 — 업무 거절 밖의 실패(여기서는 읽지 못하는 Tool Policy)가 isError 가 아니라 HTTP 500 으로 나간다.
    @Test
    void aFailureOnTheRetryIsAToolErrorNotAnHttpError() throws Exception {
        seatDecider();
        String call = createIssue("Revenue total is off");
        String requestState = ask(call);
        // put 이 캐시를 비운다 — 그 뒤 깨뜨려야 다음 읽기가 깨진 문서를 만난다
        toolPolicyService.setDefaultAllow(true);
        textStoreService.write(TextStoreEntityType.TOOL_POLICY, "deployment", "body", "{not json");

        retry(call, requestState)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(true))
                .andExpect(jsonPath("$.error").doesNotExist());
    }

    // 물음은 가려진 인자로 섰다 — requestState 가 날 인자에 묶이면 다시 보낸 호출이 가려진 인자로는 열리지 않고, 가려지지 않은
    // 인자로 열리면 사람이 본 것과 다른 값이 쓰인다.
    @Test
    void aMaskedQuestionCompletesWithTheMaskedArguments() throws Exception {
        seatDecider();
        enforce("retry-mask", GuardrailRule.Action.MASK, GuardrailRule.Detector.PII, List.of());
        String call = createIssue("Revenue total is off for 900101-1234567");
        String requestState = ask(call);

        retry(call, requestState)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(false))
                .andExpect(jsonPath("$.result.content[0].text").value(containsString("\"decision\":\"create\"")))
                .andExpect(jsonPath("$.result.content[0].text").value(containsString("[masked:RRN]")))
                .andExpect(jsonPath("$.result.content[0].text").value(
                        not(containsString("1234567"))));
    }

    // operator tools 의 호출에는 quvi-data 의 Workflow 가 없다 — 부른 쪽의 turn 을 옮기지 않으면 답할 사람이 왜 물었는지 찾아갈 곳이 없다.
    @Test
    void aQuestionsOpeningLinePointsToTheTurnTheCallNames() throws Exception {
        seatDecider();
        String turn = "0b9f6c1e-7a52-4d38-9c11-5e2d8f4a6b70";

        openQuestion("TXN.TXN_AMT", turn);
        openQuestion("TXN.FEE_AMT", null);
        openQuestion("TXN.TAX_AMT", "not a turn id");

        assertThat(openingLine("TXN.TXN_AMT")).isEqualTo("question:QUVI_BOT:" + turn);
        assertThat(openingLine("TXN.FEE_AMT")).isEqualTo("question:QUVI_BOT");
        assertThat(openingLine("TXN.TAX_AMT")).isEqualTo("question:QUVI_BOT");
    }

    private void openQuestion(String target, String turn) throws Exception {
        MockHttpServletRequestBuilder call = decider(body("tools/call", "\"name\":\"EditIssues\",\"arguments\":{"
                + "\"op\":\"create\",\"kind\":\"QUESTION\",\"target\":\"" + target + "\",\"header\":\"Unit\","
                + "\"title\":\"Which unit is " + target + " in?\","
                + "\"options\":[{\"label\":\"won\"},{\"label\":\"thousand won\"}]}"));
        if (turn != null) {
            call.header("X-Quring-Workflow-Id", turn);
        }
        mockMvc.perform(call)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(false));
    }

    private String openingLine(String target) {
        Long id = issueService.questionsOn(DECIDER_UNIVERSE, target).get(0).id();
        return issueService.get(DECIDER_UNIVERSE, id).events().get(0).detail();
    }

    private void seatDecider() {
        User decider = User.builder()
                .userId(DECIDER_USER_ID)
                .userPwd(UserFixtures.encodedPassword(passwordEncoder, USER_PASSWORD))
                .userNm("stateless decider")
                .build();
        decider.assignUniverse(DECIDER_UNIVERSE);
        userRepository.save(decider);
        UserFixtures.grant(userRoleRepository, DECIDER_USER_ID, UserFixtures.OPERATOR_ROLES);
        // EditIssues 가 서려면 그 Universe 의 main 에 표준 context 가 있어야 한다
        seedLoader.seedInto(slVersionService.createVersionForUniverse(DECIDER_UNIVERSE, "init").getVersionId());
    }

    // 배포 규칙 — test 의 트랜잭션이 되돌려지면 정책 캐시도 비워져 다른 test 에 남지 않는다
    private void enforce(String id, GuardrailRule.Action action, GuardrailRule.Detector detector,
                         List<String> patterns) {
        guardrailPolicy.setMode(null, GuardrailPolicyService.Mode.ENFORCE);
        guardrailPolicy.put(null, id, new GuardrailRule(GuardrailRule.Direction.INBOUND, detector, action, true,
                List.of("EditIssues"), List.of("title"), null, null, patterns,
                detector == GuardrailRule.Detector.DENY_PATTERN ? "TEST" : null,
                detector == GuardrailRule.Detector.PII ? List.of("RRN") : List.of()));
    }

    private static String createIssue(String title) {
        return "\"name\":\"EditIssues\",\"arguments\":{\"op\":\"create\",\"title\":\"" + title
                + "\",\"kind\":\"SEMANTIC_LAYER\"}";
    }

    private static String elicits() {
        return "\"_meta\":{\"io.modelcontextprotocol/protocolVersion\":\"" + VERSION + "\","
                + "\"io.modelcontextprotocol/clientCapabilities\":{\"elicitation\":{\"form\":{}}}}";
    }

    private String ask(String call) throws Exception {
        String asked = mockMvc.perform(decider("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{"
                        + call + "," + elicits() + "}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.resultType").value("input_required"))
                .andExpect(jsonPath("$.result.inputRequests.decision.method").value("elicitation/create"))
                .andExpect(jsonPath("$.result.content").doesNotExist())
                .andExpect(jsonPath("$.result._meta['io.modelcontextprotocol/serverInfo'].name").value(McpSurface.ONE.getServerName()))
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(asked, "$.result.requestState");
    }

    private ResultActions retry(String call, String requestState) throws Exception {
        return mockMvc.perform(decider("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{" + call
                + ",\"requestState\":\"" + requestState + "\",\"inputResponses\":{\"decision\":{"
                + "\"action\":\"accept\",\"content\":{\"choice\":\"create\"}}}," + elicits() + "}}"));
    }

    @Test
    void theFirstRequestIsAnsweredWithoutInitializeAndMintsNoSession() throws Exception {
        mockMvc.perform(operator("prompts/list", body("prompts/list", null)))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Mcp-Session-Id"))
                .andExpect(jsonPath("$.result.prompts").isArray())
                .andExpect(jsonPath("$.result.resultType").value("complete"))
                .andExpect(jsonPath("$.result._meta['io.modelcontextprotocol/serverInfo'].name").value(McpSurface.ONE.getServerName()))
                .andExpect(jsonPath("$.result.ttlMs").isNumber())
                .andExpect(jsonPath("$.result.cacheScope").value("private"));
    }

    /** 조립하지 못한 목록은 error 다 — 빈 목록에 cache 힌트를 달면 client 는 그 실패를 ttl 동안 "도구 0개" 로 들고 있다. */
    @Test
    void aToolListThatCannotBeAssembledIsAnUncachedError() throws Exception {
        mockMvc.perform(operator("tools/list", body("tools/list", null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").doesNotExist())
                .andExpect(jsonPath("$.error.code").value(McpServer.ERR_INTERNAL))
                .andExpect(jsonPath("$.error.message").value(containsString("Universe")));
    }

    /**
     * 이 revision 의 목록이 실제로 내보내는 것 — 이어 읽기는 handle(cursor·suggestionGroup)뿐이고, session 이 번호를 든다는 안내
     * (resultIndex·SQL 결과의 nextOffset·session 에 남는 원문)는 문 하나의 목록에도, 데이터 표면의 목록에도 없다. 그 도구가 목록에 서 있으면 handle 칸이 있어야 한다.
     */
    @Test
    void noSurfaceListsSessionEraReadingInstructionsOnThisRevision() throws Exception {
        seatDecider();
        String door = mockMvc.perform(post(DOOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + McpPersonTokens.of(oauth, DECIDER_USER_ID))
                        .header("MCP-Protocol-Version", VERSION)
                        .header("Mcp-Method", "tools/list")
                        .content(body("tools/list", null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        String data = mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + oauth.firstPartyAccess(CUSTOMER_USER_ID, McpSurface.DATA, null))
                        .header("MCP-Protocol-Version", VERSION)
                        .header("Mcp-Method", "tools/list")
                        .content(body("tools/list", null)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        for (String listed : List.of(door, data)) {
            assertThat(listed).doesNotContain("resultIndex").doesNotContain("offset=nextOffset");
            // operator tools 의 읽기 도구가 말하는 nextOffset 은 잘린 본문을 이어 읽는 인자라 session 이 든 번호가 아니다 — SQL 결과의 이어 읽기만 본다.
            for (JsonNode tool : MAPPER.readTree(listed).path("result").path("tools")) {
                if ("ExecuteSql".equals(tool.path("name").asText())) {
                    assertThat(tool.toString()).doesNotContain("nextOffset");
                }
            }
            assertThat(listed.toLowerCase()).doesNotContain("the session)").doesNotContain("(on mcp, the session");
            if (listed.contains("\"ExecuteSql\"")) {
                assertThat(listed).contains("\"cursor\"");
            }
            if (listed.contains("\"SuggestAddEvalCase\"")) {
                assertThat(listed).contains("\"suggestionGroup\"");
            }
        }
    }

    @Test
    void discoverNamesBothRevisionsAndTheSurfacesCapabilities() throws Exception {
        mockMvc.perform(operator("server/discover", body("server/discover", null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.supportedVersions[0]").value(VERSION))
                .andExpect(jsonPath("$.result.supportedVersions[1]").value("2025-06-18"))
                // prompts 를 알려야 client 가 branch 슬래시 커맨드를 띄운다 — initialize 와 같은 capabilities 다.
                .andExpect(jsonPath("$.result.capabilities.prompts").exists())
                .andExpect(jsonPath("$.result.instructions").isNotEmpty())
                .andExpect(jsonPath("$.result.cacheScope").value("private"));
    }

    // quring-agent 의 MCP 클라이언트가 이 광고를 보고 Skill 을 읽는다 — 그쪽 테스트가 읽는 파일과 같은 모양이어야 한다.
    @Test
    void discoverAdvertisesTheSkillsExtensionAsTheAgentClientIsTestedToRead() throws Exception {
        String reply = mockMvc.perform(operator("server/discover", body("server/discover", null)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode advertised = MAPPER.readTree(reply).path("result").path("capabilities");
        JsonNode expected = MAPPER.readTree(Files.readString(
                Path.of("..", "contracts", "fixtures", "mcp-skills", "server-discover.json"))).path("capabilities");

        // 다른 확장(Events)은 이 표면에 따라 더해질 수 있다 — agent client 가 읽는 것은 Skills 의 선언이다.
        assertThat(advertised.path("extensions").has(SKILLS_EXTENSION)).isTrue();
        assertThat(advertised.path("extensions").path(SKILLS_EXTENSION))
                .isEqualTo(expected.path("extensions").path(SKILLS_EXTENSION));
        assertThat(advertised.path("resources")).isEqualTo(expected.path("resources"));
    }

    @Test
    void theBranchPromptWorksWithoutASession() throws Exception {
        mockMvc.perform(operator("prompts/get", body("prompts/get",
                                "\"name\":\"branch\",\"arguments\":{}"))
                        .header("Mcp-Name", "branch"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.messages[0].role").value("user"))
                .andExpect(jsonPath("$.result.resultType").value("complete"));
    }

    @Test
    void aLeftoverSessionIdIsNoIdentity() throws Exception {
        String sessionId = mockMvc.perform(post(DOOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + McpPersonTokens.of(oauth, USER_ID))
                        .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader("Mcp-Session-Id");

        // 옛 revision 이면 이 session id 로 이어 갈 수 있다. 이 revision 은 session id 를 보지 않으므로 token 이 없으면 401.
        mockMvc.perform(post(DOOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Mcp-Session-Id", sessionId)
                        .header("MCP-Protocol-Version", VERSION)
                        .header("Mcp-Method", "tools/list")
                        .content(body("tools/list", null)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void anApiKeyWithADelegatedUserIdIsNoIdentityOnThisRevision() throws Exception {
        // 사람 대신 이름을 대는 헤더는 어느 revision 에서도 신원이 아니다. 401 이 client 를 OAuth 로 보낸다.
        mockMvc.perform(post(DOOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + API_KEY_VALUE)
                        .header("X-Quvi-User-Id", USER_ID)
                        .header("MCP-Protocol-Version", VERSION)
                        .header("Mcp-Method", "tools/list")
                        .content(body("tools/list", null)))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", containsString("resource_metadata=")));
    }

    // 문 전체를 막는 바닥은 없다 — 운영 역할이 없는 사람은 들어오되 operator tools 를 받지 않는다.
    @Test
    void aPersonWithNoOperatorRoleGetsTheDataHalfOnlyOnThisRevision() throws Exception {
        String token = McpPersonTokens.of(oauth, CUSTOMER_USER_ID);
        String listed = mockMvc.perform(post(DOOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .header("MCP-Protocol-Version", VERSION)
                        .header("Mcp-Method", "tools/list")
                        .content(body("tools/list", null)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(listed).contains("\"ListTables\"").doesNotContain("\"AskData\"").doesNotContain("\"EditIssues\"").doesNotContain("\"ListContexts\"");

        mockMvc.perform(post(DOOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .header("MCP-Protocol-Version", VERSION)
                        .header("Mcp-Method", "tools/call")
                        .header("Mcp-Name", "EditIssues")
                        .content(body("tools/call", createIssue("Revenue total is off"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(true))
                .andExpect(jsonPath("$.result.content[0].text").value(containsString("does not carry EditIssues")));
    }

    // 역할이 가장 적은 사람의 거절이 빠지면 "여기 없으면 일어나지 않았다" 가 그 사람에게만 거짓이 된다.
    @Test
    void anOperatorToolRefusedForLackOfAnyOperatorRoleLeavesOneBlockedLine() throws Exception {
        String asker = "stateless-no-role-" + UUID.randomUUID();
        userRepository.save(User.builder().userId(asker).userNm(asker).build());
        String token = McpPersonTokens.of(oauth, asker);
        Map<String, String> calls = Map.of(
                "EditTable", "{\"tableName\":\"ORDERS\",\"password\":\"hunter2\"}",
                "StartEvalRun", "{}",
                "NoSuchTool", "{}");
        for (Map.Entry<String, String> call : calls.entrySet()) {
            mockMvc.perform(post(DOOR)
                            .contentType(MediaType.APPLICATION_JSON)
                            .header("Authorization", "Bearer " + token)
                            .header("MCP-Protocol-Version", VERSION)
                            .header("Mcp-Method", "tools/call")
                            .header("Mcp-Name", call.getKey())
                            .content(body("tools/call",
                                    "\"name\":\"" + call.getKey() + "\",\"arguments\":" + call.getValue())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.result.isError").value(true));
        }

        List<AuditLog> rows = auditLogRepository
                .findByActorOrderByLoggedAtDescAuditLogIdDesc(asker, PageRequest.of(0, 10)).getContent();
        assertThat(rows).extracting(AuditLog::getAction)
                .containsExactlyInAnyOrder("tool.EditTable", "tool.StartEvalRun");
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.isAllowed()).isFalse();
            assertThat(row.getReason()).isNotBlank();
        });
        AuditLog edit = rows.stream().filter(row -> "tool.EditTable".equals(row.getAction())).findFirst().orElseThrow();
        assertThat(edit.getTarget()).isEqualTo("table ORDERS");
        assertThat(edit.getRequestSummary()).contains("tableName=ORDERS").doesNotContain("hunter2");
    }

    // quring 의 줄이 든 호출 id 가 이 기록의 요청 ID 다 — 앞단이 아닌 호출자의 X-Request-Id 를 줄이 받지 않으면 두 기록이 이어지지 않는다.
    @Test
    void aTokensLineCarriesItsJtiAndTheCallersRequestId() throws Exception {
        String customer = "stateless-jti-" + UUID.randomUUID();
        userRepository.save(User.builder().userId(customer).userNm(customer).build());
        String token = McpPersonTokens.of(oauth, customer);
        String callId = UUID.randomUUID().toString();
        mockMvc.perform(post(DOOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .header("X-Request-Id", callId)
                        .header("MCP-Protocol-Version", VERSION)
                        .header("Mcp-Method", "tools/call")
                        .header("Mcp-Name", "ListTables")
                        .content(body("tools/call", "\"name\":\"ListTables\",\"arguments\":{}")))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Request-Id", callId));

        List<AuditLog> rows = auditLogRepository
                .findByActorOrderByLoggedAtDescAuditLogIdDesc(customer, PageRequest.of(0, 10)).getContent();
        assertThat(rows).isNotEmpty().allSatisfy(row -> {
            assertThat(row.getRequestId()).isEqualTo(callId);
            assertThat(row.getTokenId())
                    .isEqualTo(oauthTokens.verify(token, McpOAuthTokens.KIND_ACCESS).orElseThrow().jti())
                    .isNotNull();
            assertThat(row.getActingClient()).isNull();
        });
    }

    @Test
    void aVersionHeaderThatDisagreesWithTheBodyIsAHeaderMismatch() throws Exception {
        mockMvc.perform(post(DOOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + oauth.firstPartyAccess(USER_ID, McpSurface.BOT, null))
                        .header("MCP-Protocol-Version", "2025-06-18")
                        .header("Mcp-Method", "tools/list")
                        .content(body("tools/list", null)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value(-32020));
    }

    @Test
    void aToolCallWhoseNameHeaderDisagreesIsAHeaderMismatch() throws Exception {
        mockMvc.perform(operator("tools/call", body("tools/call", "\"name\":\"ListTables\",\"arguments\":{}"))
                        .header("Mcp-Name", "GetLog"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value(-32020));
    }

    @Test
    void aBase64EncodedNameHeaderIsDecodedBeforeTheComparison() throws Exception {
        String encoded = "=?base64?" + Base64.getEncoder()
                .encodeToString("ListTables".getBytes(StandardCharsets.UTF_8)) + "?=";
        mockMvc.perform(operator("tools/call", body("tools/call", "\"name\":\"ListTables\",\"arguments\":{}"))
                        .header("Mcp-Name", encoded))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.content").isArray());
    }

    @Test
    void anUnknownVersionListsWhatIsSupported() throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/list\",\"params\":{\"_meta\":{"
                + "\"io.modelcontextprotocol/protocolVersion\":\"2099-01-01\","
                + "\"io.modelcontextprotocol/clientCapabilities\":{}}}}";
        String response = mockMvc.perform(post(DOOR)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + API_KEY_VALUE)
                        .header("MCP-Protocol-Version", "2099-01-01")
                        .header("Mcp-Method", "tools/list")
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value(-32022))
                .andExpect(jsonPath("$.error.data.requested").value("2099-01-01"))
                .andReturn().getResponse().getContentAsString();
        assertThat(response).contains("\"" + VERSION + "\"", "\"2025-06-18\"");
    }

    @Test
    void missingClientCapabilitiesIsInvalidParams() throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"tools/list\",\"params\":{\"_meta\":{"
                + "\"io.modelcontextprotocol/protocolVersion\":\"" + VERSION + "\"}}}";
        mockMvc.perform(operator("tools/list", body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value(-32602));
    }

    @Test
    void aMethodThisRevisionRemovedIsNotFound() throws Exception {
        mockMvc.perform(operator("ping", body("ping", null)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value(-32601));
    }

    @Test
    void theGetStreamDoesNotExistInThisRevision() throws Exception {
        mockMvc.perform(get(DOOR)
                        .header("MCP-Protocol-Version", VERSION)
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isMethodNotAllowed());
    }

    @Test
    void theDataSurfaceServesAPersonsTokenWithoutASession() throws Exception {
        String token = oauth.firstPartyAccess(CUSTOMER_USER_ID, McpSurface.DATA, null);
        String response = mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + token)
                        .header("MCP-Protocol-Version", VERSION)
                        .header("Mcp-Method", "tools/list")
                        .content(body("tools/list", null)))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Mcp-Session-Id"))
                .andReturn().getResponse().getContentAsString();
        assertThat(response).contains("\"ListTables\"");
    }

    @Test
    void theDataSurfaceWithoutATokenPointsAtTheAuthorizationServer() throws Exception {
        mockMvc.perform(post(DATA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("MCP-Protocol-Version", VERSION)
                        .header("Mcp-Method", "tools/list")
                        .content(body("tools/list", null)))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists("WWW-Authenticate"));
    }

    private MockHttpServletRequestBuilder decider(String body) {
        return post(DOOR)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + McpPersonTokens.of(oauth, DECIDER_USER_ID))
                .header("MCP-Protocol-Version", VERSION)
                .header("Mcp-Method", "tools/call")
                .header("Mcp-Name", "EditIssues")
                .content(body);
    }

    private MockHttpServletRequestBuilder operator(String method, String body) {
        return post(DOOR)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + McpPersonTokens.of(oauth, USER_ID))
                .header("MCP-Protocol-Version", VERSION)
                .header("Mcp-Method", method)
                .content(body);
    }

    private static String body(String method, String params) {
        String meta = "\"_meta\":{\"io.modelcontextprotocol/protocolVersion\":\"" + VERSION + "\","
                + "\"io.modelcontextprotocol/clientCapabilities\":{}}";
        return "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":{"
                + (params == null ? meta : params + "," + meta) + "}}";
    }
}
