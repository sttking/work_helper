package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.nl2sql.Nl2sqlStatus;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalComparisonOptions;
import com.daquv.quvi.dto.eval.EvalComparisonResult;
import com.daquv.quvi.dto.eval.Verdict;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.GoldSqlTemplateResolver;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: boundary — 구동과 심판의 이음매. pred 를 만드는 쪽(LLM·Workflow·run 중지 키)이 없어도 심판은 구동이 넘기는
 *          {@link PredResponse} 만으로 Result·Time·Trajectory 를 판정하고, 같은 입력이면 같은 판정이 나온다.
 *          이 테스트에는 NL2SQL 서비스가 없다 — 심판이 구동에 기대면 세울 수 없다.
 *          (CLAUDE.md {@code Testing > Test purpose} — boundary)
 */
class EvalComparisonJudgeWithoutDriverTest {

    private static final String USER = "u-1";
    private static final String PRED_WORKFLOW = "wf-pred";
    private static final String SQL = "SELECT 1 AS v";
    private static final List<ColumnHeader> COLS = List.of(new ColumnHeader("v", ColumnType.INTEGER));
    private static final SqlResult GOLD_ROWS = new SqlResult(COLS, List.<Object[]>of(new Object[]{1}));
    private static final SqlResult OTHER_ROWS = new SqlResult(COLS, List.<Object[]>of(new Object[]{2}));

    private SqlExecutor sqlExecutor;
    private EvalComparisonJudge judge;
    private EvalCase test;

    @BeforeEach
    void setUp() {
        sqlExecutor = mock(SqlExecutor.class);
        when(sqlExecutor.execute(any(), any(), any(), any(), any())).thenReturn(GOLD_ROWS);
        DbSource connection = mock(DbSource.class);
        when(connection.resolveDialect()).thenReturn("postgres");
        when(connection.isProxy()).thenReturn(true);
        when(connection.getId()).thenReturn(1L);
        UniverseService universeService = mock(UniverseService.class);
        when(universeService.defaultDbConnectionForUniverse(any())).thenReturn(Optional.of(connection));
        SlVersionService slVersionService = mock(SlVersionService.class);
        LayerVersion main = mock(LayerVersion.class);
        when(main.getVersionId()).thenReturn(7L);
        when(slVersionService.findMainVersionForUniverse(any())).thenReturn(Optional.of(main));
        judge = EvalComparisonServiceFixtures.judgeOver(sqlExecutor, mock(ReverseCodeMappingApplier.class),
                ExecutableSqlFixtures.passthroughGateway(), slVersionService, universeService);
        test = EvalCase.builder().build();
        test.setId(100);
    }

    @Test
    void aPredThatReturnsTheGoldRowsPassesEveryAxis() {
        EvalComparisonResult r = judgeOnce(pred(GOLD_ROWS, 2, 10L), options());

        assertThat(r.getResultPassed()).isTrue();
        assertThat(r.getResultVerdict()).isEqualTo(Verdict.PASS);
        assertThat(r.getTimePassed()).isTrue();
        assertThat(r.getTrajectoryPassed()).isTrue();
        assertThat(r.getOverallPassed()).isTrue();
        assertThat(r.getWorkflowId()).isEqualTo(PRED_WORKFLOW);
        assertThat(r.getPredSql()).isEqualTo(SQL);
        assertThat(r.getTotalToolCalls()).isEqualTo(2);
        assertThat(r.getNl2sqlTimeMs()).isEqualTo(10L);
    }

    @Test
    void aPredThatReturnsOtherRowsFailsTheResultAxisOnly() {
        EvalComparisonResult r = judgeOnce(pred(OTHER_ROWS, 2, 10L), options());

        assertThat(r.getResultPassed()).isFalse();
        assertThat(r.getResultVerdict()).isEqualTo(Verdict.FAIL);
        assertThat(r.getTimePassed()).isTrue();
        assertThat(r.getTrajectoryPassed()).isTrue();
        assertThat(r.getOverallPassed()).isFalse();
    }

    @Test
    void moreToolCallsThanTheCaseAllowsFailTheTrajectoryAxisWhileTheResultStillPasses() {
        test.setMaxTotalToolCalls(3);

        EvalComparisonResult r = judgeOnce(pred(GOLD_ROWS, 12, 10L), options());

        assertThat(r.getResultPassed()).isTrue();
        assertThat(r.getTrajectoryPassed()).isFalse();
        assertThat(r.getTrajectoryFailReason()).contains("total_tool_calls=12");
        assertThat(r.getOverallPassed()).isFalse();
    }

    @Test
    void anNl2sqlTimeOverTheThresholdFailsTheTimeAxisAndNothingElse() {
        EvalComparisonResult r = judgeOnce(pred(GOLD_ROWS, 2, 31L),
                options().toBuilder().globalMaxNl2sqlTimeMs(30L).sequential(true).build());

        assertThat(r.getResultPassed()).isTrue();
        assertThat(r.getTimePassed()).isFalse();
        assertThat(r.getTrajectoryPassed()).isTrue();
        assertThat(r.getOverallPassed()).isFalse();
    }

    @Test
    void theElapsedTimeComesFromTheClockTheDriverHandsIn() {
        EvalComparisonResult r = judge.judge(test, options(), USER, openGold(), SQL, PRED_WORKFLOW, () -> 4_321L, null,
                pred(GOLD_ROWS, 2, 10L));

        assertThat(r.getExecutionTimeMs()).isEqualTo(4_321L);
    }

    @Test
    void aFailedResponseIsAResultFailureNamingTheNl2sqlFailure() {
        PredResponse failed = new PredResponse(Nl2sqlStatus.FAILED, PRED_WORKFLOW, "생성하지 못했습니다", null, false, null,
                1, Map.of(), List.of(), false, null, null, 10L, false, Map.of(), Map.of());

        EvalComparisonResult r = judgeOnce(failed, options());

        assertThat(r.getResultPassed()).isFalse();
        assertThat(r.getResultFailReason()).isEqualTo("NL2SQL failed");
        assertThat(r.getErrorMessage()).contains("생성하지 못했습니다");
    }

    private EvalComparisonResult judgeOnce(PredResponse pred, EvalComparisonOptions options) {
        return judge.judge(test, options, USER, openGold(options), SQL, PRED_WORKFLOW, () -> 0L, null, pred);
    }

    private EvalComparisonJudge.GoldRun openGold() {
        return openGold(options());
    }

    private EvalComparisonJudge.GoldRun openGold(EvalComparisonOptions options) {
        return judge.openGold(test, GoldSqlTemplateResolver.resolveWithTrace(SQL), null, options, USER, PRED_WORKFLOW);
    }

    private static EvalComparisonOptions options() {
        return EvalComparisonOptions.builder().versionId(7L).build();
    }

    private static PredResponse pred(SqlResult rows, int toolCalls, long nl2sqlTimeMs) {
        PredResponse.Sql scored = new PredResponse.Sql(0, SQL, SQL, SQL, List.of(), false, false, rows);
        return new PredResponse(Nl2sqlStatus.COMPLETED, PRED_WORKFLOW, "답", null, false, 5L, toolCalls,
                Map.of("ExecuteSql", toolCalls), List.of(), true, scored, null, nl2sqlTimeMs, false, Map.of(), Map.of());
    }
}
