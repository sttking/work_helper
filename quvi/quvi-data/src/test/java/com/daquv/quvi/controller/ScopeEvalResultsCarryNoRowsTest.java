package com.daquv.quvi.controller;

import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.ResultPreview;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.dto.eval.EvalRunResultsPageDto;
import com.daquv.quvi.dto.eval.SqlEvalResult;
import com.daquv.quvi.dto.eval.TurnOutcome;
import com.daquv.quvi.dto.eval.Verdict;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.eval.EvalCrudService;
import com.daquv.quvi.service.eval.EvalRunService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 자기 범위를 읽는 표면의 Eval 결과에는 실제 데이터 행도, 그 값을 인용하는 답·Result 축의 실패
 * 사유·오류도 실리지 않는다. 판정·SQL·Time 축과 Trajectory 축의 사유는 실린다.
 * 그 행은 운영자나 Eval Profile 로 돈 것이라 부른 사람의 Access Rule 을 거치지 않았다.
 *
 * Rule: AR-C8
 */
class ScopeEvalResultsCarryNoRowsTest {

    private EvalRunService evalRunService;
    private ScopeEvalController controller;

    @BeforeEach
    void setUp() {
        evalRunService = mock(EvalRunService.class);
        UniverseScopeGuard guard = mock(UniverseScopeGuard.class);
        when(guard.requireOwnUniverseId()).thenReturn(7L);
        controller = new ScopeEvalController(mock(EvalCrudService.class), evalRunService, guard);
    }

    @Test
    void theResultDetailCarriesNoRows() {
        when(evalRunService.getResultDetail(11L)).thenReturn(resultWithRows());

        EvalRunResultDto detail = controller.getResultDetail(11L).getBody().getData();

        assertNoRows(detail);
        assertThat(detail.getGoldSql()).isEqualTo("SELECT 1");
        assertThat(detail.getResultPassed()).isFalse();
        assertThat(detail.getResultVerdict()).isEqualTo(Verdict.FAIL);
        assertThat(detail.getTimeFailReasonText()).isEqualTo("time limit");
        assertThat(detail.getTrajectoryFailReasonText()).isEqualTo("too many calls");
        assertThat(detail.getTurnResults().get(0).getResultCategory()).isEqualTo(SqlEvalResult.Category.COLUMN_MATCH);
    }

    @Test
    void theRunResultsPageCarriesNoRows() {
        when(evalRunService.getResultsPage(eq(5L), anyLong(), anyInt())).thenReturn(EvalRunResultsPageDto.builder()
                .results(new ArrayList<>(List.of(resultWithRows()))).build());

        EvalRunResultsPageDto page = controller.getRunResults(5L, 0L, 20).getBody().getData();

        assertNoRows(page.getResults().get(0));
    }

    @Test
    void theLatestResultsCarryNoTurnRows() {
        when(evalRunService.getLatestResultsPerTestWithBaseline(eq(7L), any(), eq(EvalRunService.ResultLoad.NONE)))
                .thenReturn(new ArrayList<>(List.of(resultWithRows())));

        List<EvalRunResultDto> latest = controller.getLatestResults(null).getBody().getData();

        assertNoRows(latest.get(0));
    }

    private static EvalRunResultDto resultWithRows() {
        return EvalRunResultDto.builder()
                .id(11L)
                .goldSql("SELECT 1")
                .resultPassed(false)
                .resultVerdict(Verdict.FAIL)
                .finalAnswer("total is 4821")
                .resultFailReason("gold[4821] ≠ pred[4900]")
                .resultFailReasonText("gold[4821] ≠ pred[4900]")
                .errorMessage("NL2SQL failed: total is 4821")
                .timeFailReasonText("time limit")
                .trajectoryFailReasonText("too many calls")
                .goldResult(new SqlResult(List.of(), List.of()))
                .predResult(new SqlResult(List.of(), List.of()))
                .goldResultPreview(new ResultPreview())
                .predResultPreview(new ResultPreview())
                .turnResults(List.of(TurnOutcome.builder()
                        .goldResultPreview(new ResultPreview())
                        .predResultPreview(new ResultPreview())
                        .finalAnswer("total is 4821")
                        .resultFailReason("gold[4821] ≠ pred[4900]")
                        .resultCategory(SqlEvalResult.Category.COLUMN_MATCH)
                        .error("NL2SQL failed: total is 4821")
                        .build()))
                .build();
    }

    private static void assertNoRows(EvalRunResultDto result) {
        assertThat(result.getGoldResult()).isNull();
        assertThat(result.getPredResult()).isNull();
        assertThat(result.getGoldResultPreview()).isNull();
        assertThat(result.getPredResultPreview()).isNull();
        assertThat(result.getFinalAnswer()).isNull();
        assertThat(result.getResultFailReason()).isNull();
        assertThat(result.getResultFailReasonText()).isNull();
        assertThat(result.getErrorMessage()).isNull();
        assertThat(result.getTurnResults()).allSatisfy(turn -> {
            assertThat(turn.getGoldResultPreview()).isNull();
            assertThat(turn.getPredResultPreview()).isNull();
            assertThat(turn.getFinalAnswer()).isNull();
            assertThat(turn.getResultFailReason()).isNull();
            assertThat(turn.getError()).isNull();
        });
    }
}
