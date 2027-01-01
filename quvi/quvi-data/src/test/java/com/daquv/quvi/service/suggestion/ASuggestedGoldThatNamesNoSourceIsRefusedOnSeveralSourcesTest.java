package com.daquv.quvi.service.suggestion;

import com.daquv.quvi.agent.nl2sql.tool.dto.SuggestAddEvalCaseArgs;
import com.daquv.quvi.agent.nl2sql.tool.dto.SuggestAddEvalCaseArgs.AltGoldSqlArg;
import com.daquv.quvi.agent.nl2sql.tool.dto.SuggestAddEvalCaseArgs.FollowUpTurnArg;
import com.daquv.quvi.dto.dbbrowse.SqlQueryResultDto;
import com.daquv.quvi.dto.eval.FollowUpTurn;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.dbbrowse.AgentSqlService;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.EvalCaseSqlAnalyzer;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.eval.EvalComparisonJudge;
import com.daquv.quvi.service.eval.EvalCrudService;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 새 Eval Case Suggestion 의 Gold 가 semantic table 을 하나도 읽지 않으면, DB Source 를 여럿 든 Universe
 * 에서는 등록 전 실행 확인이 채점과 같은 사유로 거절한다. 그 Gold 는 실행 좌표 없이 저장되고 채점은 그런 Gold 를 매번
 * 거절하므로, 새 문장처럼 기본 좌표에서 돌려 "돈다" 로 통과시키지 않는다. semantic table 을 읽는 Gold 와 DB Source 가 하나인
 * Universe 의 Gold 는 그대로 돈다. 등록된 케이스의 Gold 를 바꾸는 Suggestion 도 같다 — 케이스나 그 turn 이 지목한 DB Source 에서
 * 돌려 보고, 지목이 없으면 새 케이스처럼 거절한다.
 *
 * Rule: UNI-A2
 */
class ASuggestedGoldThatNamesNoSourceIsRefusedOnSeveralSourcesTest {

    private static final Long UNIVERSE = 1L;
    private static final Long VERSION = 100L;
    private static final String USER = "editor";
    private static final String SQL = "SELECT branch_cd, amt FROM loan_raw";

    private final SqlSourceRouter router = mock(SqlSourceRouter.class);
    private final UniverseService universeService = mock(UniverseService.class);
    private final AgentSqlService agentSql = mock(AgentSqlService.class);
    private final DbSourceService dbSources = mock(DbSourceService.class);
    private GoldSqlRunCheck check;

    @BeforeEach
    void setUp() {
        LayerVersion main = mock(LayerVersion.class);
        when(main.getVersionId()).thenReturn(VERSION);
        SlVersionService slVersionService = mock(SlVersionService.class);
        when(slVersionService.findMainVersionForUniverse(UNIVERSE)).thenReturn(Optional.of(main));
        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        when(analysis.analyze(SQL, false)).thenReturn(AnalysisFixtures.analyzed().tables("loan_raw").build());
        EvalCaseSqlAnalyzer analyzer = mock(EvalCaseSqlAnalyzer.class);
        when(analyzer.createShared(eq(VERSION), eq(null), eq(USER))).thenReturn(analysis);
        when(universeService.dbSourceIdsOf(UNIVERSE)).thenReturn(List.of());
        StatementSourcePlanner planner = new StatementSourcePlanner(mock(FederationSqlRunner.class), router, analyzer,
                slVersionService, universeService, mock(DbSourceService.class));

        when(agentSql.read(any(), anyInt(), anyInt(), anyBoolean())).thenReturn(new AgentSqlService.Result(
                new SqlQueryResultDto(List.of(), List.of(), false, false, List.of(), List.of(), List.of()), null));
        when(dbSources.defaultDbSourceForTurn(USER, UNIVERSE)).thenReturn(Optional.of(mock(DbSource.class)));
        check = new GoldSqlRunCheck(agentSql, dbSources, mock(SlVersionQueryService.class), planner);
    }

    @Test
    void onSeveralSources_aGoldThatReadsNoSemanticTableIsRefusedAsGradingRefusesIt() {
        when(universeService.holdsSeveralDbSources(UNIVERSE)).thenReturn(true);
        readsNoSemanticTable();

        GoldSqlRunCheck.Outcome outcome = check.run(UNIVERSE, USER, null, SQL);

        assertThat(outcome.ran()).isFalse();
        assertThat(outcome.error()).isEqualTo(EvalComparisonJudge.NO_SOURCE_FOR_MODELLESS_GOLD);
        assertThatThrownBy(() -> check.requireRunnable(UNIVERSE, USER, null, newCase(SQL)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining(EvalComparisonJudge.NO_SOURCE_FOR_MODELLESS_GOLD);
    }

    @Test
    void onSeveralSources_aGoldThatReadsASemanticTableRuns() {
        when(universeService.holdsSeveralDbSources(UNIVERSE)).thenReturn(true);
        when(router.route(VERSION, Set.of("loan_raw")))
                .thenReturn(new SqlSourceRouter.Route(2L, List.of("loan"), null));

        assertThat(check.run(UNIVERSE, USER, null, SQL).ran()).isTrue();
    }

    @Test
    void onOneSource_aGoldThatReadsNoSemanticTableRuns() {
        when(universeService.holdsSeveralDbSources(UNIVERSE)).thenReturn(false);
        readsNoSemanticTable();

        assertThat(check.run(UNIVERSE, USER, null, SQL).ran()).isTrue();
    }

    @Test
    void onSeveralSources_aChangedGoldOfACaseThatNamesNoSourceIsRefusedAsGradingRefusesIt() {
        when(universeService.holdsSeveralDbSources(UNIVERSE)).thenReturn(true);
        readsNoSemanticTable();

        assertThatThrownBy(() -> check.requireRunnableChange(UNIVERSE, USER, null, SQL, null, null, null, List.of()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining(EvalComparisonJudge.NO_SOURCE_FOR_MODELLESS_GOLD);
    }

    @Test
    void onSeveralSources_aChangedGoldRunsOnTheSourceItsCaseOrTurnNames() {
        when(universeService.holdsSeveralDbSources(UNIVERSE)).thenReturn(true);
        readsNoSemanticTable();
        DbSource ofCase = mock(DbSource.class);
        DbSource ofTurn = mock(DbSource.class);
        when(dbSources.dbSourceOfBinding(UNIVERSE, 12L)).thenReturn(Optional.of(ofCase));
        when(dbSources.dbSourceOfBinding(UNIVERSE, 13L)).thenReturn(Optional.of(ofTurn));
        List<DbSource> ranOn = new ArrayList<>();
        when(agentSql.read(any(), anyInt(), anyInt(), anyBoolean())).thenAnswer(inv -> {
            ranOn.add(inv.<AgentSqlService.Statement>getArgument(0).connection());
            return new AgentSqlService.Result(new SqlQueryResultDto(List.of(), List.of(), false, false, List.of(),
                    List.of(), List.of()), null);
        });
        // 저장이 좌표를 잇는 규칙 그대로 — 같은 자리에서 같은 질문인 turn 만 제 좌표를 잇고, 질문이 바뀐 turn 은 케이스의 좌표로 간다.
        FollowUpTurn first = new FollowUpTurn("지난달은?", SQL);
        first.setGoldSourceId(13L);
        FollowUpTurn second = new FollowUpTurn("작년은?", SQL);
        second.setGoldSourceId(13L);
        List<Long> turnSources = EvalCrudService.goldSourceIdsAfterEdit(
                List.of(new FollowUpTurn("지난달은?", SQL), new FollowUpTurn("재작년은?", SQL)), List.of(first, second));

        check.requireRunnableChange(UNIVERSE, USER, null, SQL, List.of(new AltGoldSqlArg(SQL, "다른 정의")),
                List.of(new FollowUpTurnArg("지난달은?", SQL, null), new FollowUpTurnArg("재작년은?", SQL, null)), 12L,
                turnSources);

        assertThat(ranOn).containsExactly(ofCase, ofCase, ofTurn, ofCase);
    }

    private void readsNoSemanticTable() {
        when(router.route(VERSION, Set.of("loan_raw"))).thenReturn(new SqlSourceRouter.Route(null, List.of(), null));
    }

    private static SuggestAddEvalCaseArgs newCase(String goldSql) {
        return new SuggestAddEvalCaseArgs("지점별 대출 금액", goldSql, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null);
    }
}
