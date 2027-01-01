package com.daquv.quvi.service.suggestion;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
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
import com.daquv.quvi.agent.tool.SuggestEditEvalCaseHandler;
import com.daquv.quvi.agent.tool.EvalCaseCardFields;
import com.daquv.quvi.config.bootstrap.SeedManifest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.dto.eval.EvalCasePatch;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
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
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — agent 가 Eval Case 의 결과 비교·성능 한도 칸을 「전역 채점 설정 따름」(NULL)으로 되돌리자고 제안할 수 있고,
 * 그 되돌리기는 사람이 누른 [Apply] 만 쓴다. 되돌릴 수 있는 칸은 Eval 화면의 채점 설정 초기화가 되돌리는 아홉 칸과 같고, 카드는 칸마다
 * 지금 값 → 전역 따름을 보인다. 이미 전역을 따르는 칸은 바뀌는 것이 아니고, 한 칸에 값과 되돌리기를 함께 주면 어느 쪽인지 고르지 않고 거절한다.
 *
 * Rule: SG-A10, TI-I61
 */
class ASuggestedEditPutsScoringBackToTheGlobalSettingTest extends BaseIntegrationTest {

    private static final String OPERATOR = "tc-reset-op";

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
        universeId = universeRepository.save(Universe.builder().name("전역 따름 제안 용").build()).getUniverseId();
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
    void theToolOffersExactlyTheFieldsTheScreensResetClears() throws Exception {
        JsonNode params = JsonMappers.DEFAULT.readTree(SeedManifest.readSeededToolParameters().get("SuggestEditEvalCase"));
        List<String> offered = new ArrayList<>();
        params.path("properties").path("resetToGlobal").path("items").path("enum").forEach(f -> offered.add(f.asText()));
        assertThat(offered).containsExactlyInAnyOrderElementsOf(EvalCrudService.GLOBAL_SCORING_FIELDS);

        EvalCase t = seedCase(1, "q-all");
        evalCrudService.resetEvalSettings(universeId, branchId, Set.of(t.getId()));
        EvalCase reset = evalCaseRepository.findById(t.getId()).orElseThrow();
        assertThat(reset.getTolerance()).isNull();
        assertThat(reset.getIgnoreRowOrder()).isNull();
        assertThat(reset.getMaxTotalToolCalls()).isNull();
        assertThat(reset.getConditionCols()).as("전역 폴백이 없는 칸은 초기화가 건드리지 않는다").isEqualTo("[0]");
    }

    @Test
    void theConsoleCardShowsEachFieldGoingBackToGlobal_andWritesNothing() throws Exception {
        EvalCase t = seedCase(3, "q-console");

        Map<?, ?> r = suggest(false, Map.of("evalCaseId", 3,
                "resetToGlobal", List.of("tolerance", "ignoreRowOrder", "allowExtraColumn"), "reason", "전역과 같게"));

        Map<?, ?> suggestion = (Map<?, ?>) ((Map<?, ?>) r.get("data")).get("suggestion");
        List<?> changes = (List<?>) suggestion.get("changes");
        assertThat(changes.stream().<Object>map(c -> ((Map<?, ?>) c).get("field")).toList())
                .as("이미 전역을 따르는 칸(allowExtraColumn)은 줄이 없다").containsExactly("tolerance", "ignoreRowOrder");
        assertThat(changes).allSatisfy(c -> {
            assertThat(((Map<?, ?>) c).get("suggested")).isNull();
            assertThat(((Map<?, ?>) c).get("resetToGlobal")).isEqualTo(true);
        });
        EvalCase untouched = evalCaseRepository.findById(t.getId()).orElseThrow();
        assertThat(untouched.getTolerance()).isEqualTo(0.5);

        // 카드의 [Apply] 가 보내는 부분 변경 — 되돌리기는 칸 이름으로 간다(null 은 "그대로" 다).
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) changes;
        EvalCasePatch patch = EvalCaseCardFields.patch(rows);
        assertThat(patch.getResetToGlobal()).containsExactly("tolerance", "ignoreRowOrder");
        evalCrudService.updatePartial(t.getId(), patch);

        EvalCase after = evalCaseRepository.findById(t.getId()).orElseThrow();
        assertThat(after.getTolerance()).isNull();
        assertThat(after.getIgnoreRowOrder()).isNull();
        assertThat(after.getMaxTotalToolCalls()).as("이름을 대지 않은 칸은 그대로").isEqualTo(9);
    }

    @Test
    void anMcpSuggestionWaitsInTheQueue_andOnlyThePressPutsTheFieldsBack() throws Exception {
        EvalCase t = seedCase(4, "q-mcp");

        Map<?, ?> r = suggest(true, Map.of("evalCaseId", 4, "resetToGlobal", List.of("maxTotalToolCalls", "tolerance"),
                "reason", "자동으로 채워진 값"));
        String id = String.valueOf(((Map<?, ?>) r.get("data")).get("id"));

        assertThat(reviewService.require(universeId, id).arguments())
                .containsEntry("resetToGlobal", List.of("maxTotalToolCalls", "tolerance"));
        assertThat(evalCaseRepository.findById(t.getId()).orElseThrow().getMaxTotalToolCalls()).isEqualTo(9);

        assertThat(applyService.apply(universeId, id, branchId, null, false, OPERATOR).suggestion().status())
                .isEqualTo(Suggestion.Status.APPLIED);

        EvalCase after = evalCaseRepository.findById(t.getId()).orElseThrow();
        assertThat(after.getMaxTotalToolCalls()).isNull();
        assertThat(after.getTolerance()).isNull();
        assertThat(after.getIgnoreRowOrder()).isTrue();
    }

    @Test
    void aValueAndAResetOnTheSameFieldAreRefused_andAResetOfWhatAlreadyFollowsChangesNothing() throws Exception {
        EvalCase t = seedCase(5, "q-refuse");

        Map<?, ?> both = suggest(false, Map.of("evalCaseId", 5, "tolerance", 0.1, "resetToGlobal", List.of("tolerance"),
                "reason", "둘 다"));
        assertThat(both.get("success")).isEqualTo(false);
        assertThat(String.valueOf(both.get("error"))).contains("tolerance");

        Map<?, ?> unknown = suggest(false, Map.of("evalCaseId", 5, "resetToGlobal", List.of("conditionCols"),
                "reason", "전역이 없는 칸"));
        assertThat(unknown.get("success")).isEqualTo(false);

        Map<?, ?> already = suggest(false, Map.of("evalCaseId", 5, "resetToGlobal", List.of("allowExtraColumn"),
                "reason", "이미 전역"));
        assertThat(already.get("success")).as("바뀌는 것이 없는 제안").isEqualTo(false);

        assertThatThrownBy(() -> evalCrudService.updatePartial(t.getId(), EvalCasePatch.builder()
                .maxTotalToolCalls(3).resetToGlobal(List.of("maxTotalToolCalls")).build()))
                .isInstanceOf(BusinessException.class);
        assertThat(evalCaseRepository.findById(t.getId()).orElseThrow().getMaxTotalToolCalls()).isEqualTo(9);
    }

    private Map<?, ?> suggest(boolean viaMcp, Map<String, Object> args) throws Exception {
        SuggestEditEvalCaseHandler handler = new SuggestEditEvalCaseHandler(settingService, evalCaseRepository,
                textStoreService, evalCaseVersionService, evalCrudService, suggestionService);
        AgentState state = new AgentState();
        state.setUserId(OPERATOR);
        state.setVersionId(branchId);
        state.setViaMcp(viaMcp);
        state.setMcpSessionId("s-reset");
        return JsonMappers.DEFAULT.readValue(whenSuccess("SuggestEditEvalCase",
                handler.execute(state, "SuggestEditEvalCase", args)), Map.class);
    }

    private EvalCase seedCase(int displayNo, String question) {
        EvalCase t = evalCaseRepository.saveAndFlush(EvalCase.builder().universeId(universeId).versionId(branchId)
                .caseKey(EvalCaseVersionService.newCaseKey()).displayNo(displayNo).conditionCols("[0]")
                .ignoreRowOrder(true).tolerance(0.5).maxTotalToolCalls(9).build());
        textStoreService.write(TextStoreEntityType.EVAL_CASE, String.valueOf(t.getId()), "inputQuestion", question);
        textStoreService.write(TextStoreEntityType.EVAL_CASE, String.valueOf(t.getId()), "goldSql", "SELECT 1");
        return t;
    }
}
