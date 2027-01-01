package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.eval.EvalComparisonResult;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.dto.eval.ToolCallStepRecord;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 실행 결과는 Trajectory을 <b>재구성 가능한</b> 형태로 영속한다: 같은 도구를 두 번 부른
 *          실행에서 저장된 것만으로 호출의 순서와 인자를 되살릴 수 있어야 하고, 멀티턴에서는 각 호출이
 *          자기 턴에 귀속돼 턴 경계를 넘어 섞이지 않아야 한다. 도구별 *횟수*만 남기면 두 호출이 한 행으로
 *          접혀 이 둘이 모두 사라진다.
 *          더불어 property 로 "인자는 FULL 상세에만 실린다"(목록 payload 는 결과 개수 × 결과당 배열로
 *          곱해진다)를, refactor-safety 로 "Trajectory을 도구별로 센 값이 counts 와 일치한다"(이중 쓰기 drift
 *          감시)를 잠근다.
 *
 * <p>실 저장소(H2 + text_store)로 save→read round-trip 을 검증한다 (외부 의존성 아님 — 내부 영속 seam).
 *
 * Rule: TI-A20, TI-A24, TI-I51
 */
class EvalRunServiceToolCallStepPersistenceTest extends BaseIntegrationTest {

    @Autowired private EvalRunRepository evalRunRepository;
    @Autowired private EvalRunResultRepository evalRunResultRepository;
    @Autowired private EvalRunService evalRunService;
    @Autowired private TextStoreService textStoreService;

    @Test
    void sameToolCalledTwice_orderAndArgumentsAreReconstructible() {
        // given: 같은 도구(ExecuteSql)를 두 번 부른 실행 — counts 표에서는 한 행으로 접히는 모양
        Long runId = newRun();
        EvalComparisonResult r = EvalComparisonResult.builder()
                .overallPassed(false).resultPassed(false)
                .totalToolCalls(3)
                .toolCallCounts(Map.of("GetTableSchema", 1, "ExecuteSql", 2))
                .toolCallSteps(List.of(
                        step(0, 0, "GetTableSchema", "{\"tables\":[\"주문\"]}"),
                        step(0, 1, "ExecuteSql", "{\"sql\":\"SELECT 1 FROM 주문\"}"),
                        step(0, 2, "ExecuteSql", "{\"sql\":\"SELECT 2 FROM 주문\"}")))
                .build();

        // when
        EvalRunResult saved = EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 1, "주문 건수", r);
        EvalRunResultDto dto = evalRunService.getResultDetail(saved.getId());

        // then: 순서가 살아 있고, 두 ExecuteSql 이 각자의 인자를 들고 돌아온다
        assertThat(dto.getToolCallSteps()).hasSize(3);
        assertThat(dto.getToolCallSteps().stream().map(ToolCallStepRecord::getTool))
                .containsExactly("GetTableSchema", "ExecuteSql", "ExecuteSql");
        assertThat(dto.getToolCallSteps().get(1).getArguments()).contains("SELECT 1");
        assertThat(dto.getToolCallSteps().get(2).getArguments()).contains("SELECT 2");
    }

    @Test
    void multiTurnSteps_stayWithinTheirTurn() {
        // given: 두 턴이 각각 자기 호출을 갖는다. (turnIndex, seq) 가 케이스 안에서 호출 하나를 가리킨다.
        Long runId = newRun();
        EvalComparisonResult r = EvalComparisonResult.builder()
                .overallPassed(true).resultPassed(true)
                .toolCallSteps(List.of(
                        step(0, 0, "GetTableSchema", "{\"tables\":[\"주문\"]}"),
                        step(1, 0, "ExecuteSql", "{\"sql\":\"SELECT 1\"}"),
                        step(1, 1, "ExecuteSql", "{\"sql\":\"SELECT 2\"}")))
                .build();

        // when
        EvalRunResult saved = EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 2, "질문", r);
        List<ToolCallStepRecord> steps = evalRunService.getResultDetail(saved.getId()).getToolCallSteps();

        // then: 턴 경계를 넘어 섞이지 않는다 — 턴1의 seq 는 0 부터 다시 시작한다
        Map<Integer, List<ToolCallStepRecord>> byTurn =
                steps.stream().collect(Collectors.groupingBy(ToolCallStepRecord::getTurnIndex));
        assertThat(byTurn.get(0)).hasSize(1);
        assertThat(byTurn.get(1)).hasSize(2);
        assertThat(byTurn.get(1).stream().map(ToolCallStepRecord::getSeq)).containsExactly(0, 1);
        assertThat(byTurn.get(1).get(1).getArguments()).contains("SELECT 2");
    }

    @Test
    void listPayload_carriesStepsWithoutArguments() {
        // property: 목록/run-detail 은 결과당 배열이 결과 개수만큼 곱해진다 — 인자를 여기 실으면
        // 프록시 버퍼 초과가 그대로 재현된다.
        Long runId = newRun();
        EvalComparisonResult r = EvalComparisonResult.builder()
                .overallPassed(true).resultPassed(true)
                .toolCallSteps(List.of(step(0, 0, "ExecuteSql", "{\"sql\":\"SELECT 1\"}")))
                .build();
        EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 3, "질문", r);

        // when: 목록 경로(PREVIEW)
        List<EvalRunResultDto> page = evalRunService.getResultsPage(runId, null, 20).getResults();

        // then: 도구 이름·좌표는 있고 인자는 없다
        assertThat(page).hasSize(1);
        assertThat(page.get(0).getToolCallSteps()).hasSize(1);
        assertThat(page.get(0).getToolCallSteps().get(0).getTool()).isEqualTo("ExecuteSql");
        assertThat(page.get(0).getToolCallSteps().get(0).getArguments()).isNull();
    }

    @Test
    void stepsCountedByTool_matchCounts() {
        // refactor-safety: Trajectory과 counts 는 당분간 이중 쓰기다. 둘이 어긋나면 화면이 같은 실행을
        // 두 숫자로 보여준다. (멀티턴은 이 단정을 걸 수 없다 — 케이스 레벨 counts 가 턴별 합이다.)
        Long runId = newRun();
        EvalComparisonResult r = EvalComparisonResult.builder()
                .overallPassed(true).resultPassed(true)
                .totalToolCalls(3)
                .toolCallCounts(Map.of("GetTableSchema", 1, "ExecuteSql", 2))
                .toolCallSteps(List.of(
                        step(0, 0, "GetTableSchema", null),
                        step(0, 1, "ExecuteSql", null),
                        step(0, 2, "ExecuteSql", null)))
                .build();

        EvalRunResult saved = EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 4, "질문", r);
        EvalRunResultDto dto = evalRunService.getResultDetail(saved.getId());

        Map<String, Long> fromSteps = dto.getToolCallSteps().stream()
                .collect(Collectors.groupingBy(ToolCallStepRecord::getTool, Collectors.counting()));
        assertThat(fromSteps).containsEntry("GetTableSchema", 1L).containsEntry("ExecuteSql", 2L);
        assertThat(dto.getToolCallCounts()).containsEntry("GetTableSchema", 1).containsEntry("ExecuteSql", 2);
    }

    @Test
    void deletingRun_leavesNoOrphanArguments() {
        // invariant: 참조무결성은 app 이 소유한다. 인자 text_store 는 자기 좌표를 스스로 열거할 수
        // 없으므로, 행만 지우면 조용히 고아로 쌓인다.
        Long runId = newRun();
        EvalComparisonResult r = EvalComparisonResult.builder()
                .overallPassed(true).resultPassed(true)
                .toolCallSteps(List.of(step(0, 0, "ExecuteSql", "{\"sql\":\"SELECT 1\"}")))
                .build();
        EvalRunResult saved = EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 5, "질문", r);
        String entityId = EvalRunService.stepEntityId(saved.getId(), 0, 0);
        assertThat(textStoreService.read(TextStoreEntityType.EVAL_RUN_RESULT_TOOL_CALL_STEP,
                entityId, EvalRunService.FIELD_STEP_ARGUMENTS)).isNotNull();

        // when
        evalRunService.deleteRun(runId);

        // then
        assertThat(textStoreService.read(TextStoreEntityType.EVAL_RUN_RESULT_TOOL_CALL_STEP,
                entityId, EvalRunService.FIELD_STEP_ARGUMENTS)).isNull();
    }

    @Test
    void deletingRun_removesEveryResultsStepsAndKeepsOtherRuns() {
        // invariant: run 삭제는 result 를 묶음으로 지운다 — 묶음 경계(IN_CHUNK)를 넘는 걸음 수에서도 인자가
        // 고아로 남지 않고, 같은 번호 대의 다른 run 은 건드리지 않는다.
        Long runId = newRun();
        Long keptRunId = newRun();
        List<ToolCallStepRecord> many = new ArrayList<>();
        for (int i = 0; i < TextStoreService.IN_CHUNK * 2 + 5; i++) {
            many.add(step(0, i, "ExecuteSql", "{\"sql\":\"SELECT " + i + "\"}"));
        }
        EvalRunResult big = EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 1, "많은 호출", EvalComparisonResult.builder()
                .overallPassed(true).resultPassed(true).totalToolCalls(many.size())
                .toolCallCounts(Map.of("ExecuteSql", many.size())).toolCallSteps(many).build());
        EvalRunResult small = EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 2, "적은 호출", EvalComparisonResult.builder()
                .overallPassed(true).resultPassed(true)
                .toolCallSteps(List.of(step(0, 0, "ExecuteSql", "{\"sql\":\"SELECT 1\"}"))).build());
        EvalRunResult kept = EvalAnswers.answer(evalRunService, evalRunResultRepository, keptRunId, 1, "남는 run", EvalComparisonResult.builder()
                .overallPassed(true).resultPassed(true)
                .toolCallSteps(List.of(step(0, 0, "ExecuteSql", "{\"sql\":\"SELECT 1\"}"))).build());

        evalRunService.deleteRun(runId);

        for (EvalRunResult gone : List.of(big, small)) {
            assertThat(textStoreService.listEntityIdsByPrefix(
                    TextStoreEntityType.EVAL_RUN_RESULT_TOOL_CALL_STEP, gone.getId() + ":")).isEmpty();
        }
        assertThat(evalRunService.countPersistedResults(runId)).isZero();
        assertThat(textStoreService.read(TextStoreEntityType.EVAL_RUN_RESULT_TOOL_CALL_STEP,
                EvalRunService.stepEntityId(kept.getId(), 0, 0), EvalRunService.FIELD_STEP_ARGUMENTS)).isNotNull();
        assertThat(evalRunService.getResultDetail(kept.getId()).getToolCallSteps()).hasSize(1);
    }

    @Test
    void refusedAttempt_survivesPersistence() {
        // invariant: Prohibited Call의 판정 입력은 "막힌 시도가 있었다"는 사실이다. 영속이 그 표식을
        // 잃으면 저장된 Trajectory은 막힌 시도를 실행된 호출로 보여주고, 지난 run 을 다시 판정할 수 없다.
        Long runId = newRun();
        ToolCallStepRecord refused = ToolCallStepRecord.builder()
                .turnIndex(0).seq(1).tool("SendEmail").arguments("{\"to\":\"a@b.c\"}").refused(true).build();
        EvalComparisonResult r = EvalComparisonResult.builder()
                .overallPassed(true).resultPassed(true)
                .toolCallSteps(List.of(step(0, 0, "GetTableSchema", null), refused))
                .build();

        EvalRunResult saved = EvalAnswers.answer(evalRunService, evalRunResultRepository, runId, 6, "질문", r);
        List<ToolCallStepRecord> steps = evalRunService.getResultDetail(saved.getId()).getToolCallSteps();

        assertThat(steps).extracting(ToolCallStepRecord::getTool)
                .containsExactly("GetTableSchema", "SendEmail");
        assertThat(steps).extracting(ToolCallStepRecord::isRefused).containsExactly(false, true);
    }

    private static ToolCallStepRecord step(int turnIndex, int seq, String tool, String arguments) {
        return ToolCallStepRecord.builder()
                .turnIndex(turnIndex).seq(seq).tool(tool).arguments(arguments).maskedArguments(arguments).build();
    }

    private Long newRun() {
        EvalRun run = evalRunRepository.save(EvalRun.builder()
                .startedAt(LocalDateTime.now())
                .label("tool-call-step-test")
                // 평가 실행은 범위 단위다 — 이 테스트가 보는 것은 아니지만 축 없이는 태어나지 않는다.
                .universeId(1L)
                .totalCount(0).passCount(0).failCount(0)
                .status(EvalRunStatus.RUNNING)
                .build());
        return run.getId();
    }
}
