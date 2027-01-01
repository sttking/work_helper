package com.daquv.quvi.service.eval;

import com.daquv.quvi.agent.tool.ToolState;
import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.fixture.EvalCaseVersionFixtures;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.tool.ToolHandler;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.tool.SuggestAddEvalCaseHandler;
import com.daquv.quvi.agent.tool.SuggestDeleteEvalCaseHandler;
import com.daquv.quvi.agent.tool.SuggestEditEvalCaseHandler;
import com.daquv.quvi.agent.tool.EvalCaseCardFields;
import com.daquv.quvi.dto.eval.AltGoldSql;
import com.daquv.quvi.dto.eval.FollowUpTurn;
import com.daquv.quvi.dto.eval.EvalCaseCurrent;
import com.daquv.quvi.dto.eval.EvalCasePatch;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.dto.eval.EvalComparisonPatch;
import com.daquv.quvi.dto.eval.EvalComparisonSettings;
import com.daquv.quvi.entity.EvalSplit;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.suggestion.NewItemIdentity;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — agent 는 Eval Case 를 만들지도 고치지도 지우지도 못한다. 세 Suggest 도구는 아무것도 쓰지 않고,
 *          콘솔에서는 카드를 돌려준다(MCP 에서는 Suggestion 큐에 남긴다 — AnEvalCaseSuggestionWaitsForAPressTest). 쓰기는 사람이 누른 [Apply] 가
 *          부르는 API 뿐이고, 부분 변경은 넘긴 칸만 바꾸며 한 Universe 에서 한 질문은 한 정답이다.
 *
 * Rule: SG-A10, AOP-I3
 */
class EvalCaseChangeIsSuggestedNotWrittenTest extends BaseUniverseIntegrationTest {

    @Autowired private EvalCaseRepository evalCaseRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private NewItemIdentity newItemIdentity;
    @Autowired private EvalCrudService evalCrudService;
    @Autowired private EvalCaseVersionService evalCaseVersionService;
    @Autowired private SlVersionService slVersionService;

    private Long branchId;

    private final ObjectMapper json = new ObjectMapper();

    private EvalCase seedCase(Long universeId) {
        branchId = new EvalCaseVersionFixtures.Branches(slVersionService).of(universeId);
        EvalCase t = evalCaseRepository.saveAndFlush(EvalCase.builder()
                .universeId(universeId).versionId(branchId).caseKey(EvalCaseVersionService.newCaseKey()).displayNo(9).conditionCols("[1]").ignoreRowOrder(true).build());
        textStoreService.write(TextStoreEntityType.EVAL_CASE, String.valueOf(t.getId()), "inputQuestion", "나라사랑카드 구분별 고객 수");
        textStoreService.write(TextStoreEntityType.EVAL_CASE, String.valueOf(t.getId()), "goldSql", "SELECT 1");
        return t;
    }

    private SuggestEditEvalCaseHandler handler(Long universeId) {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(any())).thenReturn(universeId);
        return new SuggestEditEvalCaseHandler(settings, evalCaseRepository, textStoreService, evalCaseVersionService,
                evalCrudService, null);
    }

    private Map<?, ?> suggest(SuggestEditEvalCaseHandler h, boolean viaMcp, Map<String, Object> args) throws Exception {
        AgentState s = new AgentState();
        s.setUserId("op");
        s.setViaMcp(viaMcp);
        s.setVersionId(branchId);
        return json.readValue(whenSuccess("SuggestEditEvalCase", h.execute(s, "SuggestEditEvalCase", args)), Map.class);
    }

    @Test
    void theConsoleGetsASuggestionOfOnlyTheChangingFields_andNothingIsWritten() throws Exception {
        Long universeId = universeIdFor(1);
        EvalCase t = seedCase(universeId);

        Map<?, ?> r = suggest(handler(universeId), false, Map.of(
                "evalCaseId", 9, "conditionCols", List.of(0, 1), "ignoreRowOrder", true, "reason", "라벨까지 비교해야 한다"));

        assertThat(r.get("success")).isEqualTo(true);
        Map<?, ?> suggestion = (Map<?, ?>) ((Map<?, ?>) r.get("data")).get("suggestion");
        assertThat(suggestion.get("caseId")).isEqualTo(t.getId());
        assertThat((List<?>) suggestion.get("changes")).singleElement()
                .satisfies(c -> assertThat(((Map<?, ?>) c).get("field")).isEqualTo("conditionCols"));
        assertThat(evalCaseRepository.findById(t.getId()).orElseThrow().getConditionCols()).isEqualTo("[1]");
    }

    @Test
    void aSuggestionThatChangesNothingIsRefused() throws Exception {
        Long universeId = universeIdFor(1);
        seedCase(universeId);

        Map<?, ?> r = suggest(handler(universeId), false, Map.of(
                "evalCaseId", 9, "conditionCols", List.of(1), "reason", "그대로"));

        assertThat(r.get("success")).isEqualTo(false);
    }

    @Test
    void applyingChangesOnlyTheGivenFields() {
        EvalCase t = seedCase(universeIdFor(1));

        EvalComparisonSettings after = evalCrudService.updateComparison(t.getId(),
                EvalComparisonPatch.builder().conditionCols(List.of(0, 1)).build());

        assertThat(after.getConditionCols()).containsExactly(0, 1);
        assertThat(after.getIgnoreRowOrder()).isTrue();
        assertThat(after.getTolerance()).as("비어 있던 칸은 전역 설정을 따르는 채로").isNull();
        assertThat(textStoreService.read(TextStoreEntityType.EVAL_CASE, String.valueOf(t.getId()), "goldSql"))
                .isEqualTo("SELECT 1");

        EvalComparisonSettings cleared = evalCrudService.updateComparison(t.getId(),
                EvalComparisonPatch.builder().conditionCols(List.of()).build());
        assertThat(cleared.getConditionCols()).as("빈 배열은 조건 열 선언을 지운다").isNull();
    }

    private SettingService settings(Long universeId) {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(any())).thenReturn(universeId);
        return settings;
    }

    private Map<?, ?> call(ToolHandler<? super ToolState> h,
                           String tool, Map<String, Object> args) throws Exception {
        AgentState s = new AgentState();
        s.setUserId("op");
        s.setVersionId(branchId);
        return json.readValue(whenSuccess(tool, h.execute(s, tool, args)), Map.class);
    }

    @Test
    void anEditOfTheQuestionAndGoldIsSuggested_andNothingIsWritten() throws Exception {
        Long universeId = universeIdFor(1);
        EvalCase t = seedCase(universeId);

        Map<?, ?> r = suggest(handler(universeId), false, Map.of(
                "evalCaseId", 9, "question", "나라사랑카드 구분별 고객 수 (해지 제외)", "goldSql", "SELECT 2",
                "reason", "해지 제외가 질문에 빠져 있었다"));

        Map<?, ?> suggestion = (Map<?, ?>) ((Map<?, ?>) r.get("data")).get("suggestion");
        List<Object> fields = ((List<?>) suggestion.get("changes")).stream()
                .map(c -> (Object) ((Map<?, ?>) c).get("field")).toList();
        assertThat(fields).containsExactly("question", "goldSql");
        assertThat(textStoreService.read(TextStoreEntityType.EVAL_CASE, String.valueOf(t.getId()), "goldSql"))
                .isEqualTo("SELECT 1");
    }

    @Test
    void anAddIsSuggested_andNothingIsAdded_andAnExistingQuestionIsRefused() throws Exception {
        Long universeId = universeIdFor(1);
        seedCase(universeId);
        SuggestAddEvalCaseHandler h = new SuggestAddEvalCaseHandler(settings(universeId), newItemIdentity,
                evalCaseVersionService, null);
        long before = evalCaseRepository.count();

        Map<?, ?> r = call(h, "SuggestAddEvalCase", Map.of(
                "question", "지난달 신규 계좌 수", "goldSql", "SELECT 3", "reason", "새 질문"));
        Map<?, ?> same = call(h, "SuggestAddEvalCase", Map.of(
                "question", "나라사랑카드 구분별 고객 수", "goldSql", "SELECT 4", "reason", "같은 질문"));

        assertThat(((Map<?, ?>) ((Map<?, ?>) r.get("data")).get("suggestion")).get("kind")).isEqualTo("add");
        assertThat(same.get("success")).isEqualTo(false);
        assertThat(evalCaseRepository.count()).isEqualTo(before);
    }

    @Test
    void aDeleteIsSuggested_byTheCasesOwnId_andNothingIsDeleted() throws Exception {
        Long universeId = universeIdFor(1);
        EvalCase t = seedCase(universeId);
        SuggestDeleteEvalCaseHandler h = new SuggestDeleteEvalCaseHandler(settings(universeId), evalCaseRepository,
                textStoreService, evalCaseVersionService, null);

        Map<?, ?> r = call(h, "SuggestDeleteEvalCase", Map.of("evalCaseId", 9, "reason", "질문이 모호하다"));

        Map<?, ?> suggestion = (Map<?, ?>) ((Map<?, ?>) r.get("data")).get("suggestion");
        assertThat(suggestion.get("caseId")).as("번호가 다시 매겨져도 같은 케이스를 가리키게").isEqualTo(t.getId());
        assertThat(evalCaseRepository.findById(t.getId())).isPresent();
    }

    @Test
    void anEditCanSuggestEveryFieldTheScreenHas_andTheRewrittenTurnsKeepTheirDeclarations() throws Exception {
        Long universeId = universeIdFor(1);
        EvalCase t = seedCase(universeId);
        FollowUpTurn declared = new FollowUpTurn("다음 달은?", "SELECT 2");
        declared.setGoldSourceId(77L);
        evalCrudService.updatePartial(t.getId(), EvalCasePatch.builder().followUpTurns(List.of(declared)).build());

        Map<?, ?> r = suggest(handler(universeId), false, Map.of("evalCaseId", 9,
                "followUpTurns", List.of(Map.of("question", "다음 달은?", "goldSql", "SELECT 3")),
                "altGoldSqls", List.of(Map.of("sql", "SELECT 1 + 0", "reason", "같은 뜻")),
                "maxTotalToolCalls", 12, "reason", "후속 turn 의 정답이 바뀌었다"));

        Map<?, ?> suggestion = (Map<?, ?>) ((Map<?, ?>) r.get("data")).get("suggestion");
        assertThat(((List<?>) suggestion.get("changes")).stream().map(c -> (Object) ((Map<?, ?>) c).get("field")).toList())
                .containsExactlyInAnyOrder("followUpTurns", "altGoldSqls", "maxTotalToolCalls");

        evalCrudService.updatePartial(t.getId(), EvalCasePatch.builder()
                .followUpTurns(List.of(new FollowUpTurn("다음 달은?", "SELECT 3")))
                .altGoldSqls(List.of(new AltGoldSql("SELECT 1 + 0", "같은 뜻")))
                .maxTotalToolCalls(12).build());

        EvalCaseCurrent now = evalCrudService.readCurrent(t.getId());
        assertThat(now.getFollowUpTurns()).singleElement().satisfies(turn -> {
            assertThat(turn.getGoldSql()).isEqualTo("SELECT 3");
            assertThat(turn.getGoldSourceId()).as("같은 질문의 turn 은 선언을 잇는다").isEqualTo(77L);
        });
        assertThat(now.getAltGoldSqls()).extracting(AltGoldSql::getSql).containsExactly("SELECT 1 + 0");
        assertThat(now.getMaxTotalToolCalls()).isEqualTo(12);
        assertThat(now.getGoldSql()).isEqualTo("SELECT 1");
    }

    @Test
    void aSuggestedEvalSplitReachesTheCaseOnApply_aChangeWithoutItKeepsIt_andAnEmptyOneReturnsItToAutomatic()
            throws Exception {
        Long universeId = universeIdFor(1);
        EvalCase t = seedCase(universeId);

        Map<?, ?> r = suggest(handler(universeId), false, Map.of(
                "evalCaseId", 9, "evalSplit", "heldOut", "reason", "개선이 일반화하는지 보려고 뺀다"));
        List<Map<String, Object>> changes = json.convertValue(
                ((Map<?, ?>) ((Map<?, ?>) r.get("data")).get("suggestion")).get("changes"),
                new TypeReference<List<Map<String, Object>>>() {});
        assertThat(changes).singleElement().satisfies(c -> assertThat(c).containsEntry("field", "evalSplit")
                .containsEntry("current", "").containsEntry("suggested", "heldOut"));
        assertThat(evalCaseRepository.findById(t.getId()).orElseThrow().getEvalSplit()).isNull();

        evalCrudService.updatePartial(t.getId(), EvalCaseCardFields.patch(changes));
        assertThat(evalCaseRepository.findById(t.getId()).orElseThrow().getEvalSplit()).isEqualTo(EvalSplit.HELD_OUT);

        evalCrudService.updatePartial(t.getId(), EvalCasePatch.builder().goldSql("SELECT 2").build());
        assertThat(evalCrudService.readCurrent(t.getId()).getEvalSplit()).isEqualTo("heldOut");

        evalCrudService.updatePartial(t.getId(), EvalCasePatch.builder().evalSplit("").build());
        assertThat(evalCaseRepository.findById(t.getId()).orElseThrow().getEvalSplit()).isNull();

        assertThatThrownBy(() -> evalCrudService.updatePartial(t.getId(), EvalCasePatch.builder().evalSplit("test").build()))
                .isInstanceOf(BusinessException.class).hasMessageContaining("evalSplit");
    }

    @Test
    void applyingAPartialChangeWritesOnlyTheGivenFields_andOneQuestionHasOneAnswer() {
        Long universeId = universeIdFor(1);
        EvalCase t = seedCase(universeId);
        EvalCase other = evalCaseRepository.saveAndFlush(EvalCase.builder().universeId(universeId).versionId(branchId)
                .caseKey(EvalCaseVersionService.newCaseKey()).displayNo(10).build());
        textStoreService.write(TextStoreEntityType.EVAL_CASE, String.valueOf(other.getId()), "inputQuestion", "다른 질문");

        evalCrudService.updatePartial(t.getId(), EvalCasePatch.builder().goldSql("SELECT 2").build());

        String key = String.valueOf(t.getId());
        assertThat(textStoreService.read(TextStoreEntityType.EVAL_CASE, key, "goldSql")).isEqualTo("SELECT 2");
        assertThat(textStoreService.read(TextStoreEntityType.EVAL_CASE, key, "inputQuestion"))
                .isEqualTo("나라사랑카드 구분별 고객 수");
        assertThat(evalCaseRepository.findById(t.getId()).orElseThrow().getConditionCols()).isEqualTo("[1]");
        assertThatThrownBy(() -> evalCrudService.updatePartial(t.getId(),
                EvalCasePatch.builder().question("다른 질문").build()))
                .isInstanceOf(BusinessException.class);
    }
}
