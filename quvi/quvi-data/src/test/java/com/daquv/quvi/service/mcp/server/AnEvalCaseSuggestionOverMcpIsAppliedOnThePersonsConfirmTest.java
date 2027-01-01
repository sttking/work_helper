package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.agent.factory.ComponentFactory;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.SuggestAddEvalCaseHandler;
import com.daquv.quvi.agent.tool.SuggestDeleteEvalCaseHandler;
import com.daquv.quvi.agent.tool.SuggestEditEvalCaseHandler;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.controller.IssueController;
import com.daquv.quvi.controller.SlVersionController;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.entity.EvalSplit;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.EvalCaseVersionFixtures;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import com.daquv.quvi.service.agent.ConfirmCardApplyService;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.suggestion.AgentSuggestionService;
import com.daquv.quvi.service.suggestion.GoldSqlRunCheck;
import com.daquv.quvi.service.suggestion.NewItemIdentity;
import com.daquv.quvi.service.suggestion.SuggestionApplyService;
import com.daquv.quvi.service.suggestion.SuggestionReviewService;
import com.daquv.quvi.service.eval.EvalCaseVersionService;
import com.daquv.quvi.service.eval.EvalCrudService;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.agent.tool.ToolState;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: invariant — 배포가 켠 운영자 MCP 표면에서 Eval Case Suggest 도구(새 케이스·고치기·지우기)는 Suggestion 큐에 아무것도 남기지 않고
 * 사람에게 확인 카드로 묻는다. 카드는 콘솔 카드가 보이는 것(지금 값 → 바꿀 값, 이유)을 보이고, 받아들인 답만 대화의 Branch 에 콘솔 카드의
 * [Apply] 처럼 쓴다 — 케이스는 질문으로 다시 찾고, 여러 건 지우기는 모두 아니면 아무것도다. 받아들이지 않은 답은 아무것도 쓰지 않고 큐에도
 * 남기지 않는다. 꺼진 배포의 호출은 지금처럼 큐에 남는다. 큐의 새 Eval Case 를 대화에서 다듬어 세운 판정 카드도 보인 값 그대로 등록한다.
 *
 * Rule: SG-A10, SG-C3, SG-I14, MSF-C11
 */
class AnEvalCaseSuggestionOverMcpIsAppliedOnThePersonsConfirmTest extends BaseIntegrationTest {

    private static final String OPERATOR = "tc-confirm-op";
    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    @Autowired private AgentSuggestionService suggestionService;
    @Autowired private SuggestionReviewService reviewService;
    @Autowired private SlVersionQueryService versionQueryService;
    @Autowired private QuviRuntimeConfigurationProvider configProvider;
    @Autowired private ObjectProvider<ComponentFactory> componentFactory;
    @Autowired private EvalCrudService evalCrudService;
    @Autowired private SettingService settingService;
    @Autowired private EvalCaseRepository evalCaseRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private NewItemIdentity newItemIdentity;
    @Autowired private EvalCaseVersionService evalCaseVersionService;
    @Autowired private SlVersionService slVersionService;
    @Autowired private VersionWriteGuard versionWriteGuard;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    private Long universeId;
    private Long branchId;
    private McpPersonDecision decision;

    @BeforeEach
    void seed() {
        universeId = universeRepository.save(Universe.builder().name("Eval Case 확인 카드 용").build()).getUniverseId();
        User user = userRepository.findLive(OPERATOR).orElseGet(() -> UserFixtures.createUser(OPERATOR));
        user.assignUniverse(universeId);
        userRepository.save(user);
        branchId = new EvalCaseVersionFixtures.Branches(slVersionService).of(universeId);
        UserRoleService roles = mock(UserRoleService.class);
        lenient().when(roles.rolesOfUserId(any()))
                .thenReturn(QuviRole.expand(Set.of(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR)));
        SuggestionApplyService applyService = new SuggestionApplyService(reviewService, versionQueryService,
                configProvider, componentFactory, evalCrudService, mock(GoldSqlRunCheck.class), evalCaseRepository,
                textStoreService, versionWriteGuard, roles, transactionManager);
        decision = new McpPersonDecision(new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null),
                RequestStateUses.inMemory(), mock(ConfirmCardApplyService.class), applyService,
                mock(SlVersionController.class), mock(IssueController.class), settingService,
                mock(AuditLogService.class), mock(AuditTargetNamer.class), Clock.systemUTC());
    }

    @Test
    void anEditIsAskedWithWhatChanges_andOnlyTheAcceptedAnswerWritesIt() throws Exception {
        EvalCase t = seedCase(3, "q-edit");
        Map<String, Object> args = Map.of("evalCaseId", 3, "goldSql", "SELECT 2",
                "resetToGlobal", List.of("tolerance"), "evalSplit", "heldOut", "reason", "기간 조건이 빠졌다");

        JsonNode asked = ask(edit(), "SuggestEditEvalCase", args, true);

        assertThat(asked.path("resultType").asText()).isEqualTo("input_required");
        assertThat(message(asked)).contains("#3").contains("q-edit").contains("SELECT 1 → SELECT 2")
                .contains("follows the global setting");
        assertThat(queued()).as("큐에 아무것도 남지 않는다").isZero();
        assertThat(gold(t)).isEqualTo("SELECT 1");

        JsonNode done = answer(asked, "SuggestEditEvalCase", args, "apply");

        assertThat(done.path("isError").asBoolean()).as(done.toString()).isFalse();
        assertThat(gold(t)).isEqualTo("SELECT 2");
        assertThat(evalCaseRepository.findById(t.getId()).orElseThrow().getTolerance()).isNull();
        assertThat(evalCaseRepository.findById(t.getId()).orElseThrow().getEvalSplit()).isEqualTo(EvalSplit.HELD_OUT);
        assertThat(queued()).isZero();
    }

    @Test
    void aCancelledAnswerWritesNothing_andLeavesNothingInTheQueue() throws Exception {
        EvalCase t = seedCase(3, "q-cancel");
        Map<String, Object> args = Map.of("evalCaseId", 3, "goldSql", "SELECT 9", "reason", "r");

        JsonNode asked = ask(edit(), "SuggestEditEvalCase", args, true);
        answer(asked, "SuggestEditEvalCase", args, "cancel");

        assertThat(gold(t)).isEqualTo("SELECT 1");
        assertThat(queued()).isZero();
    }

    @Test
    void aNewCaseIsRegisteredOnTheBranchOnlyOnAccept() throws Exception {
        long before = evalCaseRepository.findByVersionIdOrderByIdAsc(branchId).size();
        Map<String, Object> args = Map.of("question", "q-new", "goldSql", "SELECT 7", "evalSplit", "train",
                "reason", "사용자가 정한 기간");

        JsonNode asked = ask(add(), "SuggestAddEvalCase", args, true);
        assertThat(message(asked)).contains("SELECT 7");
        assertThat(evalCaseRepository.findByVersionIdOrderByIdAsc(branchId)).hasSize((int) before);

        JsonNode done = answer(asked, "SuggestAddEvalCase", args, "apply");

        assertThat(done.path("isError").asBoolean()).as(done.toString()).isFalse();
        assertThat(evalCaseRepository.findByVersionIdOrderByIdAsc(branchId)).hasSize((int) before + 1)
                .last().satisfies(added -> assertThat(added.getEvalSplit()).isEqualTo(EvalSplit.TRAIN));
        assertThat(queued()).isZero();
    }

    @Test
    void aQueuedNewCaseRefinedInConversationIsRegisteredAsItsCardShowed() throws Exception {
        Suggestion s = suggestionService.suggestEvalCase(Suggestion.Source.MCP,
                AgentSuggestionService.mcpWorkflowId("s-refine"), OPERATOR, null, null,
                Map.of("question", "q-stored", "goldSql", "SELECT 1"), "r", null);
        Map<String, Object> args = Map.of("id", s.id(), "arguments",
                Map.of("question", "q-refined", "goldSql", "SELECT 8"));

        JsonNode asked = ask(componentFactory.getObject().reviewSuggestionHandler(), "ReviewSuggestion", args, false);
        assertThat(message(asked)).contains("q-refined").contains("SELECT 8").doesNotContain("q-stored");

        JsonNode done = answer(asked, "ReviewSuggestion", args, "apply");

        assertThat(done.path("isError").asBoolean()).as(done.toString()).isFalse();
        List<EvalCase> cases = evalCaseRepository.findByVersionIdOrderByIdAsc(branchId);
        EvalCase added = cases.get(cases.size() - 1);
        assertThat(gold(added)).isEqualTo("SELECT 8");
        assertThat(textStoreService.read(TextStoreEntityType.EVAL_CASE, String.valueOf(added.getId()),
                "inputQuestion")).isEqualTo("q-refined");
        assertThat(reviewService.require(universeId, s.id()).status()).isEqualTo(Suggestion.Status.APPLIED);
    }

    @Test
    void severalCasesAreDeletedTogetherByTheirQuestions() throws Exception {
        EvalCase a = seedCase(3, "q-a");
        EvalCase b = seedCase(4, "q-b");
        EvalCase kept = seedCase(5, "q-kept");
        Map<String, Object> args = Map.of("evalCaseIds", List.of(3, 4), "reason", "5번과 같은 질문");

        JsonNode asked = ask(delete(), "SuggestDeleteEvalCase", args, true);
        assertThat(message(asked)).contains("#3, #4");

        JsonNode done = answer(asked, "SuggestDeleteEvalCase", args, "apply");

        assertThat(done.path("isError").asBoolean()).as(done.toString()).isFalse();
        assertThat(evalCaseRepository.existsById(a.getId())).isFalse();
        assertThat(evalCaseRepository.existsById(b.getId())).isFalse();
        assertThat(evalCaseRepository.existsById(kept.getId())).isTrue();
    }

    @Test
    void turnedOff_theCallLeavesItsSuggestionInTheQueueAsBefore() throws Exception {
        EvalCase t = seedCase(3, "q-off");
        Map<String, Object> args = Map.of("evalCaseId", 3, "goldSql", "SELECT 2", "reason", "r");

        JsonNode asked = ask(edit(), "SuggestEditEvalCase", args, false);

        assertThat(queued()).isEqualTo(1);
        assertThat(message(asked)).contains("Suggestion queue");
        assertThat(gold(t)).isEqualTo("SELECT 1");
    }

    // ─── helpers ───

    private JsonNode ask(ToolHandler<? super ToolState> handler, String tool, Map<String, Object> args,
                         boolean onConfirm) throws Exception {
        AgentState state = new AgentState();
        state.setUserId(OPERATOR);
        state.setVersionId(branchId);
        state.setViaMcp(true);
        state.setMcpSessionId("s-confirm");
        state.setMcpClientCanAsk(true);
        state.setEvalCaseApplyOnConfirm(onConfirm);
        String raw = handler.execute(state, tool, args);
        ObjectNode result = MAPPER.createObjectNode();
        result.putArray("content").addObject().put("type", "text").put("text", raw);
        return decision.afterCall(request(), true, OPERATOR, tool, args, branchId, result);
    }

    private JsonNode answer(JsonNode asked, String tool, Map<String, Object> args, String choice) {
        ObjectNode params = MAPPER.createObjectNode().put("requestState", asked.path("requestState").asText());
        params.putObject("inputResponses").putObject(McpPersonDecision.INPUT_KEY).put("action", "accept")
                .putObject("content").put(McpPersonDecision.CHOICE, choice);
        return decision.resume(params, OPERATOR, tool, args, () -> branchId);
    }

    private static JsonNode request() {
        ObjectNode request = MAPPER.createObjectNode();
        ObjectNode meta = request.putObject("params").putObject("_meta");
        meta.put(McpServer.META_PROTOCOL_VERSION, "2026-07-28");
        meta.putObject(McpServer.META_CLIENT_CAPABILITIES).putObject("elicitation").putObject("form");
        return request;
    }

    private static String message(JsonNode asked) {
        return asked.path("inputRequests").path(McpPersonDecision.INPUT_KEY).path("params").path("message").asText();
    }

    private int queued() {
        return reviewService.window(universeId, Suggestion.Status.PENDING, SuggestionReviewService.Sort.RECENT, 0, 50)
                .total();
    }

    private String gold(EvalCase t) {
        return textStoreService.read(TextStoreEntityType.EVAL_CASE, String.valueOf(t.getId()), "goldSql");
    }

    private SuggestEditEvalCaseHandler edit() {
        return new SuggestEditEvalCaseHandler(settingService, evalCaseRepository, textStoreService,
                evalCaseVersionService, evalCrudService, suggestionService);
    }

    private SuggestAddEvalCaseHandler add() {
        return new SuggestAddEvalCaseHandler(settingService, newItemIdentity, evalCaseVersionService, suggestionService);
    }

    private SuggestDeleteEvalCaseHandler delete() {
        return new SuggestDeleteEvalCaseHandler(settingService, evalCaseRepository, textStoreService,
                evalCaseVersionService, suggestionService);
    }

    private EvalCase seedCase(int displayNo, String question) {
        EvalCase t = evalCaseRepository.saveAndFlush(EvalCase.builder().universeId(universeId).versionId(branchId)
                .caseKey(EvalCaseVersionService.newCaseKey()).displayNo(displayNo).tolerance(0.5).build());
        textStoreService.write(TextStoreEntityType.EVAL_CASE, String.valueOf(t.getId()), "inputQuestion", question);
        textStoreService.write(TextStoreEntityType.EVAL_CASE, String.valueOf(t.getId()), "goldSql", "SELECT 1");
        return t;
    }
}
