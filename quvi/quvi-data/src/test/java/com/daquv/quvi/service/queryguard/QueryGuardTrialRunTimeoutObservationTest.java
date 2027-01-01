package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.sql.PhysicalSqlGateways;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteService.MeasuredRun;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityService;
import com.daquv.quvi.entity.QueryGuardExecutionSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.net.SocketTimeoutException;
import java.sql.SQLException;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-08-21. 운영자 1회 실측(trial-run, Bench 의 "미측정 실측")에 두 가지가 겹쳐 있었다.
 *
 * <p>(1) <b>드라이버가 끊어 예외로 끝난 실행</b>을 전부 "SQL 오류"로 처리해 관측을 남기지 않았다. 캡 안에
 * 완주한 SQL 만 timeout 으로 기록되니 <b>느릴수록 증거가 안 남는</b> 역설이 생겨, 실측이 없어 판정측 pool 에
 * 실리지 못하는 BLOCKED 행을 운영자가 손으로 느린 증거로 만들 방법이 없었다.</p>
 *
 * <p>(2) 실행을 공용 실행기(고객 NL2SQL 과 <b>같은 풀</b>, 시간 제한 없음)로 보내, 느린가를 확인하려고
 * 일부러 던진 무거운 SQL 이 고객 트래픽용 커넥션을 무제한으로 물었다. JDBC 는 야간과 같은 격리 실행기로
 * 돌아야 한다.</p>
 *
 * <p>둘이 만나는 지점이 이 클래스의 계약이다: 격리 실행기는 <b>운영자 취소도 timeout 으로 분류</b>한다
 * (드라이버가 stmt.cancel 을 SQLSTATE 57014 로 주고, 느린 SQL 의 cancel 과 구분할 수단이 없다). 그래서
 * 취소 여부를 먼저 가르지 않으면 우리가 끊은 실행이 "이 SQL 은 느리다"로 pool 에 기록된다.</p>
 *
 * Rule: YJ-Q040, YJ-Q041
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class QueryGuardTrialRunTimeoutObservationTest {

    private static final long CONN_ID = 4_201L;
    private static final long SQL_ID = 77L;
    private static final int CAP_MS = 30_000;
    private static final String RUN_ID = "run-1";
    private static final String SQL = "SELECT * FROM a CROSS JOIN b";

    @Mock private SimilarityService similarityService;
    @Mock private QueryGuardSqlLifecycleService lifecycle;
    @Mock private QueryGuardSettingsResolver settingsResolver;
    @Mock private DbSourceRepository dbConnectionRepository;
    @Mock private SqlExecutor sqlExecutor;
    @Mock private QueryGuardExecuteService executeService;
    @Mock private QueryGuardTrialRunRegistry trialRunRegistry;
    @Mock private QueryGuardMeasurementOperator measurementOperator;

    private QueryGuardSimilarityProbeService probe;

    @BeforeEach
    void setUp() {
        probe = new QueryGuardSimilarityProbeService(similarityService, lifecycle, settingsResolver,
                dbConnectionRepository, sqlExecutor, PhysicalSqlGateways.passthrough(),
                executeService, trialRunRegistry, measurementOperator);
        useConnection(ConnectionFixtures.createConnection(CONN_ID, DbType.POSTGRESQL));
        when(settingsResolver.executeTimeoutMsFor(any())).thenReturn(CAP_MS);
        // 프로브는 누른 사람이 아니라 이 연결의 담당자 권한으로 나간다.
        when(measurementOperator.operatorOf(CONN_ID)).thenReturn("curator");
        // Bench 의 "미측정 실측"은 preview 만 갖고 있어 sqlId 만 보낸다 — 본문은 서버가 푼다.
        when(lifecycle.readSql(SQL_ID)).thenReturn(SQL);
        when(trialRunRegistry.wasCancelled(CONN_ID, RUN_ID)).thenReturn(false);
    }

    private void useConnection(DbSource conn) {
        conn.setId(CONN_ID);
        when(dbConnectionRepository.findById(CONN_ID)).thenReturn(Optional.of(conn));
    }

    /** 격리 실행기가 캡에 걸어 끊은 실행 — 소요는 wall-clock 이 아니라 캡 값이다(실행기 규약). */
    private void isolatedRunHitsCap() {
        when(executeService.executeMeasuredOnce(any(), any(), any(), any()))
                .thenReturn(MeasuredRun.measured(true, true, CAP_MS));
    }

    @Test
    @DisplayName("JDBC 1회 실측은 야간과 같은 격리 실행기로 돈다 — 고객 NL2SQL 과 같은 공용 풀로 보내지 않는다")
    void jdbcRunUsesIsolatedExecutor() {
        isolatedRunHitsCap();

        Map<String, Object> out = probe.trialRun(CONN_ID, SQL_ID, null, RUN_ID);

        assertThat(out.get("capEnforced")).isEqualTo(true);
        verify(executeService).executeMeasuredOnce(any(),
                argThat(executable -> SQL.equals(executable.sql())), any(), any());
        // 공용 실행기는 캡이 없다 — 여기로 새면 무거운 SQL 이 고객 트래픽용 커넥션을 무제한으로 문다.
        verify(sqlExecutor, never()).execute(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("캡에 걸려 끊긴 실행도 timeout 실측으로 남는다 — 캡 안에 완주해야만 기록되지 않는다")
    void cappedRunIsRecordedAsTimeout() {
        isolatedRunHitsCap();

        Map<String, Object> out = probe.trialRun(CONN_ID, SQL_ID, null, RUN_ID);

        assertThat(out.get("status")).isEqualTo("TIMEOUT");
        assertThat(out.get("timedOut")).isEqualTo(true);
        assertThat(out.get("recorded")).isEqualTo(true);
        // 느림의 증거지 실행 실패가 아니다 — 화면이 "SQL 오류"로 읽으면 항목이 미측정으로 남는다.
        assertThat(out.get("error")).isNull();
        // 소요를 캡 미만으로 적으면 지금 임계로 다시 계산한 라벨이 자기 timed_out 기록과 어긋난다.
        ArgumentCaptor<Long> ms = ArgumentCaptor.forClass(Long.class);
        verify(lifecycle).recordExecution(eq(SQL_ID), eq(QueryGuardExecutionSource.TRIAL),
                ms.capture(), eq(true), eq(true));
        assertThat(ms.getValue()).isGreaterThanOrEqualTo(CAP_MS);
    }

    @Test
    @DisplayName("운영자가 끊은 실행은 timeout 이 아니다 — 격리 실행기가 취소를 timeout 으로 분류해 돌려줘도 취소가 먼저다")
    void operatorCancelIsNotATimeout() {
        // 실행기는 stmt.cancel() 을 SQLSTATE 57014 로 받아 timeout 으로 분류한다 — 그대로 믿으면
        // 우리가 끊은 실행이 "이 SQL 은 느리다"로 pool 에 들어간다.
        isolatedRunHitsCap();
        when(trialRunRegistry.wasCancelled(CONN_ID, RUN_ID)).thenReturn(true);

        Map<String, Object> out = probe.trialRun(CONN_ID, SQL_ID, null, RUN_ID);

        assertThat(out.get("status")).isEqualTo("CANCELLED");
        assertThat(out.get("timedOut")).isEqualTo(false);
        assertThat(out.get("recorded")).isEqualTo(false);
        verify(lifecycle, never()).recordExecution(anyLong(), any(), any(), anyBoolean(), anyBoolean());
    }

    @Test
    @DisplayName("구문·권한 오류는 여전히 관측이 아니다 — 에러 SQL 이 빠르다고 기록되면 학습이 오염된다")
    void sqlErrorIsStillNotAnObservation() {
        when(executeService.executeMeasuredOnce(any(), any(), any(), any()))
                .thenReturn(MeasuredRun.rejected("syntax error at or near \"FROM\""));

        Map<String, Object> out = probe.trialRun(CONN_ID, SQL_ID, null, RUN_ID);

        assertThat(out.get("status")).isEqualTo("ERROR");
        assertThat(out.get("timedOut")).isEqualTo(false);
        assertThat(out.get("recorded")).isEqualTo(false);
        assertThat(out.get("error")).isNotNull();
        verify(lifecycle, never()).recordExecution(anyLong(), any(), any(), anyBoolean(), anyBoolean());
    }

    @Test
    @DisplayName("PROXY 는 공용 실행기로 가고 캡이 실행을 끊지 못한다 — 끊긴 척하지 않도록 capEnforced=false 로 알린다")
    void proxyFallsBackToSharedExecutorAndSaysCapIsNotEnforced() {
        useConnection(ConnectionFixtures.createProxyConnection());
        // gateway 가 끊은 응답. 문구에는 timeout 이라는 말이 없다 — 타입으로 갈려야 한다.
        when(sqlExecutor.execute(any(), any(), any(), any(), any(), any()))
                .thenThrow(new RuntimeException("StatementCallback; uncategorized SQLException",
                        new SocketTimeoutException("Read timed out")));

        Map<String, Object> out = probe.trialRun(CONN_ID, SQL_ID, null, RUN_ID);

        assertThat(out.get("capEnforced")).isEqualTo(false);
        assertThat(out.get("status")).isEqualTo("TIMEOUT");
        assertThat(out.get("recorded")).isEqualTo(true);
        verify(executeService, never()).executeMeasuredOnce(any(), any(), any(), any());
    }

    @Test
    @DisplayName("PROXY 경로의 취소도 timeout 이 아니다 — 드라이버가 취소를 timeout 과 같은 SQLSTATE 로 준다")
    void proxyCancelIsNotATimeout() {
        useConnection(ConnectionFixtures.createProxyConnection());
        when(trialRunRegistry.wasCancelled(CONN_ID, RUN_ID)).thenReturn(true);
        when(sqlExecutor.execute(any(), any(), any(), any(), any(), any()))
                .thenThrow(new RuntimeException("statement cancelled",
                        new SQLException("canceling statement due to user request", "57014")));

        Map<String, Object> out = probe.trialRun(CONN_ID, SQL_ID, null, RUN_ID);

        assertThat(out.get("status")).isEqualTo("CANCELLED");
        assertThat(out.get("recorded")).isEqualTo(false);
        verify(lifecycle, never()).recordExecution(anyLong(), any(), any(), anyBoolean(), anyBoolean());
    }
}
