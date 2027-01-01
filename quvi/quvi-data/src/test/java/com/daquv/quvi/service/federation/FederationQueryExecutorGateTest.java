package com.daquv.quvi.service.federation;

import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.StatementCancelBinding;
import com.daquv.quvi.service.queryguard.QueryGuardSettingsResolver;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.util.CancelScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.sql.SQLTimeoutException;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 게이트는 <b>고객 DB 로 SQL 이 나가는 자리</b>에 서고, 판정 대상은 그 문장이
 *          실제로 갈 DbSource 이다. federation 추출 slice 도 예외가 아니며, 고객 DB 가 아닌 실행
 *          (substrate 조립·첨부 표 slice)은 대상이 아니다. 상한이 끊은 추출은 느림 실측으로 남지만 turn 의 중지가 끊은
 *          추출은 남지 않는다 — 끊은 쪽이 우리이므로 그 문장은 있던 자리에 둔다.
 *
 * <p>기능 경로가 아니라 seam 에 서야 하는 이유가 이 테스트의 존재 이유다 — 자리를 기능으로 잡으면
 * 새 실행 경로가 생길 때마다 조용히 구멍이 나고, 그 구멍은 사고가 나야 보인다.
 *
 * Rule: YJ-Q005, YJ-Q029, YJ-Q034, YJ-Q036, YJ-Q041
 */
@ExtendWith(MockitoExtension.class)
class FederationQueryExecutorGateTest {

    private static final String WORKFLOW = "wf-gate";
    private static final String USER = "user-1";
    private static final String MAIN_SCAN = "SELECT product_name FROM products";

    @Mock private SqlExecutor sqlExecutor;
    @Mock private FederationSubstrate federationSubstrate;
    @Mock private QueryGuardGateService gate;

    private DbSource dbConnection;

    @BeforeEach
    void setUp() {
        dbConnection = ConnectionFixtures.createOracleConnection();
        lenient().when(federationSubstrate.getSliceMaxRows()).thenReturn(100_000);
        lenient().when(federationSubstrate.openSliceSink(anyString(), anyString()))
                .thenReturn(mock(FederationSliceSink.class));
        lenient().when(federationSubstrate.query(eq(WORKFLOW), anyString()))
                .thenReturn(new SqlResult(
                        List.of(new ColumnHeader("product_name", ColumnType.VARCHAR)),
                        List.<Object[]>of(new Object[]{"AiCFO"})));
    }

    private FederationQueryExecutor executor() {
        return new FederationQueryExecutor(
                sqlExecutor, federationSubstrate,
                null, null, null, null,
                new LoadLineageRegistry(), BeanProviders.of(gate), BeanProviders.absent());
    }

    /** 고객 DB 로 나가는 추출. */
    private static FederationQueryExecutor.Extraction mainExtraction() {
        return new FederationQueryExecutor.Extraction(
                ExecutableSqlFixtures.of(MAIN_SCAN), "products", null);
    }

    private void run() {
        FederationQueryExecutor executor = executor();
        executor.extractAndLoad(WORKFLOW, USER, dbConnection, mainExtraction(), null, null);
    }

    private static QueryGuardGateService.QueryGuardGateDecision decision(boolean block) {
        return QueryGuardGateService.QueryGuardGateDecision.builder()
                .skipped(false)
                .similarityBlock(block)
                .rationale(List.of("test"))
                .neighbors(List.of())
                .sqlId(7L)
                .build();
    }

    @Test
    @DisplayName("추출 문장은 게이트를 지나고, 판정에 쓰이는 연결은 그 문장이 갈 연결이다")
    void extractionSlice_isJudgedAgainstTheConnectionItWillRunOn() {
        when(gate.federationGateMode()).thenReturn(QueryGuardGateService.FederationGateMode.OBSERVE);
        when(gate.evaluate(anyString(), any(), anyString(), anyString())).thenReturn(decision(false));

        run();

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<DbSource> conn = ArgumentCaptor.forClass(DbSource.class);
        verify(gate).evaluate(sql.capture(), conn.capture(), eq(USER), eq(WORKFLOW));
        // 첨부 표 slice 는 고객 DB 가 아니라 DuckDB 로 간다 — 판정 대상이 아니다.
        assertThat(sql.getValue()).isEqualTo(MAIN_SCAN);
        assertThat(conn.getValue()).isSameAs(dbConnection);
    }

    @Test
    @DisplayName("실행 뒤 실측을 되돌린다 — 실측 없이는 이 문장이 어느 pool 인지 말할 수 없다")
    void extractionSlice_feedsMeasuredElapsedBack() {
        when(gate.federationGateMode()).thenReturn(QueryGuardGateService.FederationGateMode.OBSERVE);
        when(gate.evaluate(anyString(), any(), anyString(), anyString())).thenReturn(decision(false));

        run();

        verify(gate).recordActualOutcome(eq(7L), eq(false), any());
    }

    @Test
    @DisplayName("시간 초과가 아닌 실패(문법·권한)는 실측으로 남지 않는다 — 빨리 끝난 SQL 로 보여 승격 후보가 되면 안 된다")
    void nonTimeoutFailure_leavesNoObservation() {
        when(gate.federationGateMode()).thenReturn(QueryGuardGateService.FederationGateMode.OBSERVE);
        when(gate.evaluate(anyString(), any(), anyString(), anyString())).thenReturn(decision(false));
        when(sqlExecutor.executeForFederationStreaming(any(), any(), anyString(), anyString(), anyInt(), any(), any()))
                .thenThrow(new IllegalStateException("ORA-00942: table or view does not exist"));

        assertThatThrownBy(this::run).isInstanceOf(RuntimeException.class);

        verify(gate, never()).recordActualOutcome(any(), anyBoolean(), any());
    }

    @Test
    @DisplayName("상한이 끊은 추출은 timeout 실측으로 남는다")
    void cutByTheCap_isKeptAsATimeoutObservation() {
        when(gate.federationGateMode()).thenReturn(QueryGuardGateService.FederationGateMode.OBSERVE);
        when(gate.evaluate(anyString(), any(), anyString(), anyString())).thenReturn(decision(false));
        when(sqlExecutor.executeForFederationStreaming(any(), any(), anyString(), anyString(), anyInt(), any(), any()))
                .thenThrow(cutStatement());

        assertThatThrownBy(this::run).isInstanceOf(RuntimeException.class);

        verify(gate).recordActualOutcome(eq(7L), eq(true), any());
    }

    @Test
    @DisplayName("turn 의 중지가 끊은 추출은 실측으로 남지 않는다 — 드라이버는 상한과 같은 취소 코드로 답하지만 끊은 쪽은 우리다")
    void cutByTheTurnStop_leavesNoObservation() {
        when(gate.federationGateMode()).thenReturn(QueryGuardGateService.FederationGateMode.OBSERVE);
        when(gate.evaluate(anyString(), any(), anyString(), anyString())).thenReturn(decision(false));
        when(sqlExecutor.executeForFederationStreaming(any(), any(), anyString(), anyString(), anyInt(), any(), any()))
                .thenThrow(cutStatement());
        CancelScope turn = new CancelScope();
        turn.cancel();

        try (CancelScope.Registration bound = StatementCancelBinding.bind(turn)) {
            assertThatThrownBy(this::run).isInstanceOf(RuntimeException.class);
        }

        verify(gate, never()).recordActualOutcome(any(), anyBoolean(), any());
    }

    private static RuntimeException cutStatement() {
        return new IllegalStateException("statement cut", new SQLTimeoutException("canceling statement", "57014"));
    }

    @Test
    @DisplayName("observe 단계에서는 차단 판정이어도 추출이 돈다 — 판정만 쌓는다")
    void observeMode_recordsTheBlockButLetsTheExtractionRun() {
        when(gate.federationGateMode()).thenReturn(QueryGuardGateService.FederationGateMode.OBSERVE);
        when(gate.evaluate(anyString(), any(), anyString(), anyString())).thenReturn(decision(true));

        run();

        verify(sqlExecutor).executeForFederationStreaming(
                eq(ExecutableSqlFixtures.of(MAIN_SCAN)), any(), anyString(), anyString(), anyInt(), any(), any());
    }

    @Test
    @DisplayName("observe 단계가 돌린 차단 판정 추출의 실측은 자리를 옮기지 않는다 — 빨리 끝나도 BLOCKED 에 남는다")
    void observeMode_judgedBlockRun_isMeasuredWithoutPlacement() {
        when(gate.federationGateMode()).thenReturn(QueryGuardGateService.FederationGateMode.OBSERVE);
        when(gate.evaluate(anyString(), any(), anyString(), anyString())).thenReturn(decision(true));

        run();

        verify(gate).recordJudgedBlockOutcome(eq(7L), eq(false), any());
        verify(gate, never()).recordActualOutcome(any(), anyBoolean(), any());
    }

    @Test
    @DisplayName("block 단계에서는 추출이 고객 DB 로 나가기 전에 멈춘다")
    void blockMode_refusesBeforeTheStatementReachesTheCustomerDb() {
        when(gate.federationGateMode()).thenReturn(QueryGuardGateService.FederationGateMode.BLOCK);
        QueryGuardGateService.QueryGuardGateDecision blocked = decision(true);
        when(gate.evaluate(anyString(), any(), anyString(), anyString())).thenReturn(blocked);

        assertThatThrownBy(this::run)
                .isInstanceOf(FederationQueryExecutor.FederationException.class)
                .satisfies(e -> {
                    FederationQueryExecutor.FederationException refusal = (FederationQueryExecutor.FederationException) e;
                    assertThat(refusal.getKind()).isEqualTo(FederationQueryExecutor.FederationException.Kind.GATE_BLOCKED);
                    // 거절은 판정을 싣는다 — 호출자가 가장 가까운 안전한 형태를 돌려줄 근거다.
                    assertThat(refusal.getGateDecision()).isSameAs(blocked);
                });

        verify(sqlExecutor, never()).executeForFederationStreaming(
                any(), any(), anyString(), anyString(), anyInt(), any(), any());
    }

    @Test
    @DisplayName("보고서·Data Endpoint·알림 조건이 쓰는 셰이핑 실행은 추출 단계가 observe 여도 main 의 막는 단계로 판정된다")
    void shapedStreaming_isGatedBeforeTheStatementReachesTheCustomerDb() {
        // 한 문장 실행은 추출 조각이 아니다 — 추출 단계(observe)가 아니라 nl2sql·편집기와 같은 막는 단계를 따른다.
        lenient().when(gate.federationGateMode()).thenReturn(QueryGuardGateService.FederationGateMode.OBSERVE);
        when(gate.evaluate(anyString(), any(), anyString(), anyString())).thenReturn(decision(true));
        SemanticSqlGateway semanticSqlGateway = mock(SemanticSqlGateway.class);
        when(semanticSqlGateway.rewrite(any())).thenReturn(ExecutableSqlFixtures.rewritten(MAIN_SCAN));
        when(semanticSqlGateway.toExecutable(any(), any())).thenReturn(ExecutableSqlFixtures.executable(MAIN_SCAN));
        FederationQueryExecutor executor = new FederationQueryExecutor(
                sqlExecutor, federationSubstrate,
                null, null, semanticSqlGateway, null,
                new LoadLineageRegistry(), BeanProviders.of(gate), BeanProviders.absent());

        assertThatThrownBy(() -> executor.executeShapedStreaming(MAIN_SCAN, dbConnection, WORKFLOW, USER,
                FederationQueryExecutor.REPORT_STREAM_BATCH, mock(SqlExecutor.RowBatchHandler.class)))
                .isInstanceOf(FederationQueryExecutor.FederationException.class);

        verify(gate).evaluate(eq(MAIN_SCAN), eq(dbConnection), eq(USER), eq(WORKFLOW));
        verify(sqlExecutor, never()).executeStreaming(any(), any(), any(), any(), anyInt(), any(), any());
    }

    @Test
    @DisplayName("판정하지 않는 추출 단계는 없다 — 옛 off 설정도 observe 로 읽힌다")
    void noExtractionStageSkipsTheJudgment() {
        QueryGuardSettingsResolver resolver = new QueryGuardSettingsResolver(
                null, "02:00", "06:00", 30000, 0.5, 20, 3, 30, 100, 30, "off");

        assertThat(resolver.federationGateMode()).isEqualTo(QueryGuardGateService.FederationGateMode.OBSERVE);
        assertThat(QueryGuardGateService.FederationGateMode.values())
                .extracting(QueryGuardGateService.FederationGateMode::stage)
                .doesNotContain(QueryGuardGateService.Stage.OFF);
    }

    @Test
    @DisplayName("게이트가 없는 배포(Query Guard 미구성)는 추출이 그대로 돈다")
    void withoutTheGateBean_extractionRunsUnchanged() {
        new FederationQueryExecutor(
                sqlExecutor, federationSubstrate,
                null, null, null, null,
                new LoadLineageRegistry(), BeanProviders.absent(), BeanProviders.absent())
                .extractAndLoad(WORKFLOW, USER, dbConnection, mainExtraction(), null, null);

        verify(sqlExecutor).executeForFederationStreaming(
                eq(ExecutableSqlFixtures.of(MAIN_SCAN)), any(), anyString(), anyString(), anyInt(), any(), any());
    }
}
