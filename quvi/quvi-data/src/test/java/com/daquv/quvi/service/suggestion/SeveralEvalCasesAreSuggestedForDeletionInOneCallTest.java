package com.daquv.quvi.service.suggestion;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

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
import com.daquv.quvi.agent.tool.SuggestDeleteEvalCaseHandler;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.suggestion.Suggestion;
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
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.eval.EvalCaseVersionService;
import com.daquv.quvi.service.eval.EvalCrudService;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.util.JsonMappers;

/**
 * Purpose: invariant — agent 는 Eval Case 여럿을 한 번에 지우자고 제안할 수 있고(Eval 화면의 고른 것 [삭제]), 그래도 아무것도
 * 지우지 않는다. 콘솔에서는 카드 하나가 모든 케이스를 내부 id 로 들고, MCP 에서는 케이스마다 Suggestion 하나가 큐에 남아 각자 질문으로
 * 케이스를 다시 찾는다(지우면 뒤 번호가 바뀐다). 번호 하나라도 이 Branch 에 없으면 아무것도 제안하지 않는다.
 *
 * Rule: SG-A10, SG-I13
 */
class SeveralEvalCasesAreSuggestedForDeletionInOneCallTest extends BaseIntegrationTest {

    private static final String OPERATOR = "tc-bulk-delete-op";

    @Autowired private AgentSuggestionService suggestionService;
    @Autowired private SuggestionReviewService reviewService;
    @Autowired private SlVersionQueryService versionQueryService;
    @Autowired private QuviRuntimeConfigurationProvider configProvider;
    @Autowired private ObjectProvider<ComponentFactory> componentFactory;
    @Autowired private EvalCrudService evalCrudService;
    @Autowired private SettingService settingService;
    @Autowired private EvalCaseRepository evalCaseRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private EvalCaseVersionService evalCaseVersionService;
    @Autowired private SlVersionService slVersionService;
    @Autowired private VersionWriteGuard versionWriteGuard;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    private Long universeId;
    private Long branchId;
    private SuggestionApplyService applyService;

    @BeforeEach
    void seed() {
        universeId = universeRepository.save(Universe.builder().name("여러 건 지우기 용").build()).getUniverseId();
        User user = userRepository.findLive(OPERATOR).orElseGet(() -> UserFixtures.createUser(OPERATOR));
        user.assignUniverse(universeId);
        userRepository.save(user);
        branchId = new EvalCaseVersionFixtures.Branches(slVersionService).of(universeId);
        UserRoleService roles = mock(UserRoleService.class);
        lenient().when(roles.rolesOfUserId(any()))
                .thenReturn(QuviRole.expand(Set.of(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR)));
        applyService = new SuggestionApplyService(reviewService, versionQueryService, configProvider,
                componentFactory, evalCrudService, mock(GoldSqlRunCheck.class), evalCaseRepository, textStoreService,
                versionWriteGuard, roles, transactionManager);
    }

    @Test
    void theConsoleCardHoldsEveryCase_andWritesNothing() throws Exception {
        EvalCase a = seedCase(2, "q-a", "SELECT 1");
        EvalCase b = seedCase(5, "q-b", "SELECT 2");
        long before = evalCaseRepository.count();

        Map<?, ?> r = suggest(false, Map.of("evalCaseIds", List.of(2, 5), "reason", "둘 다 모호하다"));

        Map<?, ?> suggestion = (Map<?, ?>) ((Map<?, ?>) r.get("data")).get("suggestion");
        assertThat(suggestion.get("kind")).isEqualTo("delete");
        assertThat(suggestion.get("evalCaseIds")).isEqualTo(List.of(2, 5));
        assertThat(((List<?>) suggestion.get("cases")).stream().<Object>map(c -> ((Map<?, ?>) c).get("caseId")).toList())
                .containsExactly(a.getId(), b.getId());
        assertThat((List<?>) suggestion.get("changes")).hasSize(4);
        assertThat(evalCaseRepository.count()).isEqualTo(before);
    }

    @Test
    void overMcpEachCaseWaitsAsItsOwnSuggestion_andEachPressFindsItsCaseByQuestion() throws Exception {
        EvalCase a = seedCase(2, "q-a", "SELECT 1");
        EvalCase b = seedCase(3, "q-b", "SELECT 2");
        EvalCase kept = seedCase(4, "q-kept", "SELECT 3");

        Map<?, ?> r = suggest(true, Map.of("evalCaseIds", List.of(2, 3), "reason", "4번과 같은 질문"));

        List<?> ids = (List<?>) ((Map<?, ?>) r.get("data")).get("ids");
        assertThat(ids).hasSize(2);
        assertThat(ids).extracting(id -> reviewService.require(universeId, String.valueOf(id)).place())
                .containsExactly("q-a", "q-b");
        assertThat(evalCaseRepository.existsById(a.getId())).isTrue();

        // 앞 것을 지우면 뒤 번호가 당겨진다 — 그래도 둘째는 질문으로 제 케이스를 짚는다.
        for (Object id : ids) {
            assertThat(applyService.apply(universeId, String.valueOf(id), branchId, null, false, OPERATOR)
                    .suggestion().status()).isEqualTo(Suggestion.Status.APPLIED);
        }
        assertThat(evalCaseRepository.existsById(a.getId())).isFalse();
        assertThat(evalCaseRepository.existsById(b.getId())).isFalse();
        assertThat(evalCaseRepository.existsById(kept.getId())).isTrue();
    }

    @Test
    void aNumberNotOnTheBranchRefusesTheWholeCall() throws Exception {
        seedCase(2, "q-a", "SELECT 1");

        Map<?, ?> mcp = suggest(true, Map.of("evalCaseIds", List.of(2, 9), "reason", "모호하다"));
        Map<?, ?> console = suggest(false, Map.of("evalCaseIds", List.of(2, 9), "reason", "모호하다"));

        assertThat(mcp.get("success")).isEqualTo(false);
        assertThat(String.valueOf(mcp.get("error"))).contains("#9");
        assertThat(console.get("success")).isEqualTo(false);
        assertThat(reviewService.window(universeId, Suggestion.Status.PENDING, SuggestionReviewService.Sort.RECENT, 0, 50)
                .total()).as("아무것도 큐에 남지 않는다").isZero();
    }

    @Test
    void theFormerSingleNumberArgumentIsStillRead() throws Exception {
        EvalCase a = seedCase(2, "q-a", "SELECT 1");

        Map<?, ?> r = suggest(false, Map.of("evalCaseId", 2, "reason", "모호하다"));

        Map<?, ?> suggestion = (Map<?, ?>) ((Map<?, ?>) r.get("data")).get("suggestion");
        assertThat(suggestion.get("caseId")).as("한 건은 지금까지의 카드 그대로").isEqualTo(a.getId());
        assertThat(suggestion.containsKey("cases")).isFalse();
    }

    private Map<?, ?> suggest(boolean viaMcp, Map<String, Object> args) throws Exception {
        SuggestDeleteEvalCaseHandler handler = new SuggestDeleteEvalCaseHandler(settingService, evalCaseRepository,
                textStoreService, evalCaseVersionService, suggestionService);
        AgentState state = new AgentState();
        state.setUserId(OPERATOR);
        state.setVersionId(branchId);
        state.setViaMcp(viaMcp);
        state.setMcpSessionId("s-bulk");
        return JsonMappers.DEFAULT.readValue(whenSuccess("SuggestDeleteEvalCase",
                handler.execute(state, "SuggestDeleteEvalCase", args)), Map.class);
    }

    private EvalCase seedCase(int displayNo, String question, String gold) {
        EvalCase t = evalCaseRepository.saveAndFlush(EvalCase.builder().universeId(universeId).versionId(branchId)
                .caseKey(EvalCaseVersionService.newCaseKey()).displayNo(displayNo).build());
        textStoreService.write(TextStoreEntityType.EVAL_CASE, String.valueOf(t.getId()), "inputQuestion", question);
        textStoreService.write(TextStoreEntityType.EVAL_CASE, String.valueOf(t.getId()), "goldSql", gold);
        return t;
    }
}
