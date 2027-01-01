package com.daquv.quvi.service.sql;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.util.PromptDates;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sql.analyze.AnalysisFixtures;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.access.AccessShaper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Semantic SQL 은 <b>정해진 다섯을 정해진 순서로</b> 거친다:
 * 포맷 치환 → 이름 해소 → 값 해소 → 암호화 표시(PROXY 만) → 권한 셰이핑. 실행 경로가 그 목록에서 고르지 않는다.
 *
 * <p>순서가 곧 계약인 이유 둘을 각각 잠근다:
 * <ul>
 *   <li>이름 해소는 <b>포맷 치환이 끝난</b> 문장을 본다 — 아직 메우지 않은 자리가 든 문장은
 *       파싱조차 되지 않거나, 되더라도 다른 문장이다.</li>
 *   <li>권한 셰이핑은 <b>이름이 풀린</b> 문장을 본다 — 뒤집히면 규칙이 논리 이름에 걸려, 실제로
 *       나가는 문장에는 아무 근거가 없다.</li>
 *   <li>읽기 전용 판정은 <b>셰이핑 전</b> 문장을 본다 — 셰이핑본은 값을 채우지 않은 자리를 담아
 *       다시 파싱되지 않는다.</li>
 * </ul>
 *
 * Rule: AS-I11, PX-IENC5, PX-IENC6, SL-I13, SX-A2, SX-A5, SX-C2, SX-C3, SX-I1, SX-I3, SX-I4
 */
class SemanticSqlPipelineOrderTest {

    private static final String AUTHORED = "SELECT amt FROM Orders WHERE d >= '{{today}}'";
    private static final String RESOLVED = "SELECT amt FROM sales.t_order WHERE d >= '{today}'";
    private static final String SHAPED = RESOLVED + " AND dept = 'D1'";
    // UTC 로는 1월 31일, KST 로는 2월 1일 0시 반 — 포맷 치환이 KST 의 "오늘"을 쓰는지까지 가른다.
    private static final Clock KST_JUST_PAST_MIDNIGHT =
            Clock.fixed(Instant.parse("2026-01-31T15:30:00Z"), PromptDates.zone());

    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L)
            .dbType(DbType.POSTGRESQL)
            .connectionType(ConnectionType.JDBC)
            .databaseName("db")
            .build();

    @Test
    @DisplayName("넷은 포맷 → 이름·값 → 권한 순으로 걸린다 — 각 층은 앞 층의 결과를 본다")
    void layersSeeTheOutputOfTheLayerBefore() {
        AtomicReference<String> analyzed = new AtomicReference<>();
        AtomicReference<String> compiled = new AtomicReference<>();
        AtomicReference<String> shapedInput = new AtomicReference<>();

        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        when(analysis.analyze(any(), anyBoolean())).thenAnswer(inv -> {
            analyzed.set(inv.getArgument(0));
            return AnalysisFixtures.analyzed().rewrittenSql(RESOLVED).comparisonSites().build();
        });
        when(analysis.compile(any())).thenAnswer(inv -> {
            compiled.set(inv.getArgument(0));
            return AnalysisFixtures.compiled(1, true, "SELECT");
        });

        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.applyAccessRules(any(), any(), any())).thenAnswer(inv -> {
            shapedInput.set(inv.getArgument(0));
            return AccessShaper.ShapeResult.shaped(SHAPED, List.of(), List.of());
        });

        SemanticSqlGateway gateway = ExecutableSqlFixtures.gatewayAt(KST_JUST_PAST_MIDNIGHT);
        SemanticSqlRequest request = SemanticSqlRequest.builder()
                .sql(AUTHORED)
                .userId("u-1")
                .connection(CONNECTION)
                .option(SqlExecutionOption.EXECUTE)
                .analysis(analysis)
                .accessShaper(shaper)
                .build();

        SemanticSqlGateway.Rewritten rewritten = gateway.rewrite(request);
        SemanticSqlGateway.Executable executable = gateway.toExecutable(rewritten, request);

        // ① 포맷 치환이 이름 해소보다 먼저 — 분석기에 도착한 문장에는 메울 자리가 남아 있지 않다.
        assertThat(analyzed.get()).isEqualTo("SELECT amt FROM Orders WHERE d >= '20260201'");
        assertThat(rewritten.rewrites()).first().isEqualTo(ExecutionRewrite.date("{{today}}", "20260201"));
        // ② 권한 셰이핑이 이름 해소보다 나중 — 규칙은 풀린 이름 위에 걸린다.
        assertThat(shapedInput.get()).isEqualTo(RESOLVED);
        // ③ 읽기 전용 판정은 셰이핑 전 문장을 본다 — 셰이핑본은 다시 파싱되지 않는다.
        assertThat(compiled.get()).isEqualTo(RESOLVED);
        // ④ 실행에 넘어가는 것은 넷을 다 거친 문장이다.
        assertThat(executable.sql().sql()).isEqualTo(SHAPED);
        assertThat(executable.unshapedSql()).isEqualTo(RESOLVED);
    }

    @Test
    @DisplayName("권한을 지킬 수 없으면 실행문이 만들어지지 않는다 — 원문으로 떨어지지 않는다")
    void aRefusedStatementNeverBecomesExecutable() {
        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        when(analysis.analyze(any(), anyBoolean()))
                .thenReturn(AnalysisFixtures.analyzed().rewrittenSql(RESOLVED).comparisonSites().build());
        when(analysis.compile(any())).thenReturn(AnalysisFixtures.compiled(1, true, "SELECT"));

        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.applyAccessRules(any(), any(), any()))
                .thenReturn(AccessShaper.ShapeResult.rejected(SHAPED, "필수 규칙을 적용할 수 없습니다", List.of()));

        SemanticSqlGateway gateway = ExecutableSqlFixtures.gateway();
        SemanticSqlRequest request = SemanticSqlRequest.builder()
                .sql(AUTHORED)
                .userId("u-1")
                .connection(CONNECTION)
                .option(SqlExecutionOption.EXECUTE)
                .analysis(analysis)
                .accessShaper(shaper)
                .build();

        SemanticSqlGateway.Executable executable =
                gateway.toExecutable(gateway.rewrite(request), request);

        assertThat(executable.rejected()).isTrue();
        assertThat(executable.sql()).isNull();
        assertThat(executable.rejectReason()).contains("필수 규칙");
    }

    @Test
    @DisplayName("읽기 전용이 아닌 문장은 실행문이 되지 않는다 — 셰이핑까지 가지도 않는다")
    void aWriteStatementNeverBecomesExecutable() {
        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        when(analysis.analyze(any(), anyBoolean()))
                .thenReturn(AnalysisFixtures.analyzed().rewrittenSql(RESOLVED).comparisonSites().build());
        when(analysis.compile(any())).thenReturn(AnalysisFixtures.compiled(1, false, "DELETE"));

        AccessShaper shaper = mock(AccessShaper.class);

        SemanticSqlGateway gateway = ExecutableSqlFixtures.gateway();
        SemanticSqlRequest request = SemanticSqlRequest.builder()
                .sql(AUTHORED)
                .userId("u-1")
                .connection(CONNECTION)
                .option(SqlExecutionOption.EXECUTE)
                .analysis(analysis)
                .accessShaper(shaper)
                .build();

        SemanticSqlGateway.Executable executable =
                gateway.toExecutable(gateway.rewrite(request), request);

        assertThat(executable.sql()).isNull();
        assertThat(executable.compileError()).contains("read-only");
        org.mockito.Mockito.verifyNoInteractions(shaper);
    }

    private static final String ENC_SQL = "SELECT acct FROM account WHERE acct = '110-234'";
    private static final String ENC_WRAPPED = "SELECT acct FROM account WHERE acct = '{{enc.PA:110-234}}'";

    private static Map<String, Object> encManifest() {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("name", "acct");
        element.put("column", "acct");
        element.put("enc_key", "PA");
        element.put("dec_key", "PD");
        return Map.of("semantic_tables", List.of(Map.of(
                "name", "account", "node_relation", Map.of("alias", "account"),
                "columns", List.of(element))));
    }

    private static SemanticSqlGateway.Executable runEnc(ConnectionType type, AtomicReference<String> shapedInput) {
        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        when(analysis.analyze(any(), anyBoolean()))
                .thenReturn(AnalysisFixtures.analyzed().rewrittenSql(ENC_SQL).comparisonSites().build());
        when(analysis.compile(any())).thenReturn(AnalysisFixtures.compiled(1, true, "SELECT"));

        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.manifest()).thenReturn(encManifest());
        when(shaper.encryptionKeys(any())).thenReturn(EncWrapper.Keys.of(encManifest()));
        when(shaper.applyAccessRules(any(), any(), any())).thenAnswer(inv -> {
            shapedInput.set(inv.getArgument(0));
            return AccessShaper.ShapeResult.notApplied(inv.getArgument(0));
        });

        DbSource connection = DbSource.builder()
                .id(8L).dbType(DbType.POSTGRESQL).connectionType(type).databaseName("db").build();
        SemanticSqlGateway gateway = ExecutableSqlFixtures.gateway();
        SemanticSqlRequest request = SemanticSqlRequest.builder()
                .sql(ENC_SQL)
                .userId("u-1")
                .connection(connection)
                .option(SqlExecutionOption.EXECUTE)
                .analysis(analysis)
                .accessShaper(shaper)
                .build();
        return gateway.toExecutable(gateway.rewrite(request), request);
    }

    @Test
    @DisplayName("PROXY 연결이면 암호화 표시가 셰이핑 앞에 걸리고, 복호화 목록이 실행문에 붙는다 — 저장본은 감싸기 전 본문")
    void encryptionMarkingRunsBeforeShapingOnProxy() {
        AtomicReference<String> shapedInput = new AtomicReference<>();

        SemanticSqlGateway.Executable executable = runEnc(ConnectionType.PROXY, shapedInput);

        assertThat(shapedInput.get()).isEqualTo(ENC_WRAPPED);
        assertThat(executable.sql().sql()).isEqualTo(ENC_WRAPPED);
        assertThat(executable.sql().proxyParams()).isEqualTo(Map.of("decrypt", Map.of("columns", List.of(
                Map.of("index", 0, "resultColumn", "acct", "sourceColumn", "acct", "decryptKeyName", "PD")))));
        // 저장물이 이 관문을 다시 지나면 이미 감싼 값은 거부된다 — 그래서 감싸기 전 본문이 남아야 한다.
        assertThat(executable.unshapedSql()).isEqualTo(ENC_SQL);
    }

    @Test
    @DisplayName("PROXY 가 아니면 정책명이 있어도 감싸지 않는다 — 토큰이 DB 로 가면 예외 없이 0 건이 된다")
    void encryptionMarkingIsSkippedOffProxy() {
        AtomicReference<String> shapedInput = new AtomicReference<>();

        SemanticSqlGateway.Executable executable = runEnc(ConnectionType.JDBC, shapedInput);

        assertThat(executable.sql().sql()).isEqualTo(ENC_SQL);
        assertThat(executable.sql().proxyParams()).isNull();
    }

    @Test
    @DisplayName("PROXY 에서 감쌀 수 없는 조건은 실행문이 되지 않고, 고치면 풀리는 거부로 돌아온다")
    void unwrappableConditionIsRefusedBeforeShaping() {
        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        String like = "SELECT acct FROM account WHERE acct LIKE '110%'";
        when(analysis.analyze(any(), anyBoolean()))
                .thenReturn(AnalysisFixtures.analyzed().rewrittenSql(like).comparisonSites().build());
        when(analysis.compile(any())).thenReturn(AnalysisFixtures.compiled(1, true, "SELECT"));
        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.manifest()).thenReturn(encManifest());
        when(shaper.encryptionKeys(any())).thenReturn(EncWrapper.Keys.of(encManifest()));

        DbSource connection = DbSource.builder()
                .id(8L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.PROXY).databaseName("db").build();
        SemanticSqlGateway gateway = ExecutableSqlFixtures.gateway();
        SemanticSqlRequest request = SemanticSqlRequest.builder()
                .sql(like).userId("u-1").connection(connection)
                .option(SqlExecutionOption.EXECUTE).analysis(analysis).accessShaper(shaper).build();

        SemanticSqlGateway.Executable executable = gateway.toExecutable(gateway.rewrite(request), request);

        assertThat(executable.sql()).isNull();
        assertThat(executable.compileError()).contains("LIKE");
        verify(shaper, never()).applyAccessRules(any(), any(), any());
    }

    @Test
    @DisplayName("암호화 컬럼 처리가 예외로 실패하면 거부 사유에 예외 문구를 싣지 않는다 — 고정 문구만 나간다")
    void encryptionFailureReasonCarriesNoExceptionText() {
        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        when(analysis.analyze(any(), anyBoolean()))
                .thenReturn(AnalysisFixtures.analyzed().rewrittenSql(ENC_SQL).comparisonSites().build());
        when(analysis.compile(any())).thenReturn(AnalysisFixtures.compiled(1, true, "SELECT"));
        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.manifest()).thenReturn(encManifest());
        when(shaper.encryptionKeys(any())).thenThrow(new IllegalStateException("manifest 내부 구조 노출 문구"));

        DbSource connection = DbSource.builder()
                .id(8L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.PROXY).databaseName("db").build();
        SemanticSqlGateway gateway = ExecutableSqlFixtures.gateway();
        SemanticSqlRequest request = SemanticSqlRequest.builder()
                .sql(ENC_SQL).userId("u-1").connection(connection)
                .option(SqlExecutionOption.EXECUTE).analysis(analysis).accessShaper(shaper).build();

        SemanticSqlGateway.Executable executable = gateway.toExecutable(gateway.rewrite(request), request);

        assertThat(executable.sql()).isNull();
        assertThat(executable.compileError()).isEqualTo(EncWrapper.PROCESSING_FAILED_REASON);
    }

    @Test
    @DisplayName("답의 문장을 물리 이름으로 옮겨 Access Rule 조건을 빼고 돌려도 그 조건이 다시 걸린다")
    void physicalSqlWithoutTheRuleConditionIsShapedAgain() {
        // 사람이 편집기에 쓴 Physical SQL — 답에서 보였을 권한 조건(DEPT_NO = 'D1')이 빠져 있다.
        String typed = "SELECT * FROM emp_info";
        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        when(analysis.analyze(any(), anyBoolean()))
                .thenReturn(AnalysisFixtures.analyzed().rewrittenSql(typed).comparisonSites().build());
        when(analysis.compile(any())).thenReturn(AnalysisFixtures.compiled(1, true, "SELECT"));

        Map<String, Object> manifest = Map.of(
                "semantic_tables", List.of(Map.of(
                        "name", "emp",
                        "node_relation", Map.of("alias", "emp_info"),
                        "columns", List.of(Map.of("name", "dept", "column", "DEPT_NO")),
                        "access_rules", List.of(Map.of(
                                "type", "where", "enforcement", "mandatory", "expression", "DEPT_NO = 'D1'")))),
                "expressions", List.of());
        AccessShaper shaper = new AccessShaper(new SemanticLayerLoader(null, null) {
            @Override
            public Map<String, Object> loadSemanticLayer() {
                return manifest;
            }
        }, "postgres");

        SemanticSqlGateway gateway = ExecutableSqlFixtures.gateway();
        SemanticSqlRequest request = SemanticSqlRequest.builder()
                .sql(typed)
                .userId("u-1")
                .connection(CONNECTION)
                .option(SqlExecutionOption.EXECUTE)
                .analysis(analysis)
                .accessShaper(shaper)
                .build();

        SemanticSqlGateway.Executable executable =
                gateway.toExecutable(gateway.rewrite(request), request);

        assertThat(executable.accessApplied()).isTrue();
        // 거부 모드(기본)는 * 를 semantic 컬럼으로 편다 — 셰이핑은 편 문장에 걸린다.
        assertThat(executable.sql().sql())
                .isEqualTo("SELECT DEPT_NO FROM (SELECT * FROM emp_info WHERE (DEPT_NO = 'D1')) emp_info");
    }

    @Test
    @DisplayName("소스 판정이 다른 연결을 짚으면 셰이핑은 호출자의 셰이퍼가 아니라 그 소스의 셰이퍼로 걸린다")
    void shapingFollowsTheSourceDecidedNotTheCallersShaper() {
        SqlAnalysisService analysis = mock(SqlAnalysisService.class);
        when(analysis.compile(any())).thenReturn(AnalysisFixtures.compiled(1, true, "SELECT"));
        AccessShaper callers = mock(AccessShaper.class);
        AccessShaper derived = mock(AccessShaper.class);
        when(derived.applyAccessRules(any(), any(), any()))
                .thenReturn(AccessShaper.ShapeResult.shaped(SHAPED, List.of(), List.of()));

        DbSource other = DbSource.builder()
                .id(9L).dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC).databaseName("db2").build();
        StatementTargetResolver.Target target =
                new StatementTargetResolver.Target(other, derived, "postgres", analysis);
        SemanticSqlGateway.Rewritten rewritten = new SemanticSqlGateway.Rewritten(RESOLVED, null, List.of(),
                List.of(), Map.of(), Map.of(), Set.of(), null, null, target);

        SemanticSqlGateway gateway = ExecutableSqlFixtures.gateway();
        SemanticSqlRequest request = SemanticSqlRequest.builder()
                .sql(AUTHORED).userId("u-1").connection(CONNECTION)
                .option(SqlExecutionOption.EXECUTE).analysis(analysis).accessShaper(callers).build();

        SemanticSqlGateway.Executable executable = gateway.toExecutable(rewritten, request);

        assertThat(executable.sql().sql()).isEqualTo(SHAPED);
        verify(derived).applyAccessRules(any(), any(), any());
        verifyNoInteractions(callers);
    }
}
