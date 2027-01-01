package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.dto.dbbrowse.SqlQueryResultDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.AccessRefusalException;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.document.DocumentFunctionRunner;
import com.daquv.quvi.service.federation.AssemblyFunctionRefusal;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.FederationSubstrate;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sql.access.AccessDenialGrade;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlRequest;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 질의 agent 밖의 ExecuteSql(agent·데이터 표면의 직접 쓰기)은 두 DB Source 를 걸친 Federation SQL 을 한
 * 소스로 보내지 않고 조각으로 나눠 돈다. 조각은 이 경로의 관문을 지나고, 조립 결과는 계보로 되짚은 원본 컬럼의 Masking 으로 가려진다. 나눌 모양이
 * 아닌 문장은 전과 같이 한 소스에서 돈다. Federation SQL 은 세션에 보관하지 않는다. 바깥 문장의 실행 오류는 보관한 결과의 조립과
 * 같은 거절로 쓴 쪽에 간다. 나눠 돈 문장도 한 소스에서 돈 문장처럼 조각마다 실행 전에 풀린 이름을 결과에 실어 돌려준다.
 *
 * <p>Purpose: invariant — 바깥 문장이 조각의 열 규칙이 가린 컬럼을 짚어 substrate 에서 "그런 컬럼 없음" 으로 끊기면, 조립 실패가
 * 아니라 단일 소스로 쓴 같은 위반과 같은 {@code access_column_denied} 거절로 쓴 쪽에 간다. 조각의 DB 가 그 조각이 가린 컬럼을 없다고
 * 해도 같다 — 다른 조각만 가린 이름이면 그 조각의 오타라 DB 의 실패 그대로다.
 *
 * Rule: FED-I13.1, FED-C7, AS-I14
 */
class AgentSqlFederationSqlTest {

    private static final String USER = "u-operator";
    private static final Long VERSION = 11L;
    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).databaseName("db").build();
    private static final String FEDERATION = "WITH federation_orders AS (SELECT cust_id, region, phone FROM Orders),\n"
            + "federation_grades AS (SELECT cust_id, grade FROM Grades)\n"
            + "SELECT o.region, o.phone FROM federation_orders o JOIN federation_grades g ON o.cust_id = g.cust_id";

    private final List<String> sentToDatabase = new ArrayList<>();
    private final List<String> gatedPieces = new ArrayList<>();
    private final FederationSqlRunner runner = mock(FederationSqlRunner.class);
    private RuntimeException executableFailure;
    private List<AccessShaper.AppliedRule> pieceRules = List.of();
    private List<AccessShaper.KnownColumnList> knownColumnLists = List.of();
    private JsonNode streamedBreakdown;
    private boolean mixedSources;
    private final Map<String, List<SqlAnalysisService.AppliedRewrite>> namesByPiece = new HashMap<>();
    private final AccessShapingService shaping = mock(AccessShapingService.class);

    @Test
    void aFederationSqlRunsInPiecesAndReturnsTheAssembledRows() throws Exception {
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());
        splitInto("SELECT cust_id, region, phone FROM Orders", Map.of(), new Object[] {"서울", "010-1234-5678"});

        AgentSqlService.Result result = agentSql().read(statement(FEDERATION, false), 0, 100, false);

        assertThat(result.rows().rows()).hasSize(1);
        assertThat(gatedPieces).containsExactly("SELECT cust_id, region, phone FROM Orders");
        assertThat(sentToDatabase).isEmpty();
    }

    @Test
    void theBreakdownOfTheSplitStatementRidesTheResult() throws Exception {
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());
        streamedBreakdown = new ObjectMapper().readTree("{\"partial\":true,\"select\":[\"region\"]}");
        splitInto(null, Map.of(), new Object[] {"서울", "010-1234-5678"});

        AgentSqlService.Result result = agentSql().read(statement(FEDERATION, false), 0, 100, false);

        assertThat(result.breakdown()).isEqualTo(streamedBreakdown);
    }

    // 한 소스 문장은 실행 전에 풀린 이름을 돌려준다 — 나눠 돈 문장이 빈 목록을 내면 쓴 그대로 돈 것으로 읽혀 이름이 바뀐 뒤의
    // 해석을 확인할 수 없다.
    @Test
    void theNamesEachPieceResolvedRideTheResultOnce() throws Exception {
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());
        String orders = "SELECT cust_id, region, phone FROM Orders";
        String grades = "SELECT cust_id, grade FROM Grades";
        SqlAnalysisService.AppliedRewrite custId = new SqlAnalysisService.AppliedRewrite("COLUMN", "cust_id",
                "cust_no", null);
        namesByPiece.put(orders, List.of(new SqlAnalysisService.AppliedRewrite("TABLE", "Orders",
                "sales.t_order", null), custId));
        namesByPiece.put(grades, List.of(new SqlAnalysisService.AppliedRewrite("TABLE", "Grades",
                "crm.t_grade", null), custId));
        when(runner.prepare(FEDERATION, VERSION))
                .thenReturn(Optional.of(new FederationSqlRunner.Prepared(null, Map.of())));
        List<ColumnHeader> columns = List.of(new ColumnHeader("region", ColumnType.VARCHAR));
        when(runner.runStreaming(any(), eq(VERSION), eq(USER), anyString(), anyString(), any(), any()))
                .thenAnswer(inv -> {
                    FederationSqlRunner.FragmentGate gate = inv.getArgument(5);
                    gate.gate(orders, CONNECTION);
                    gate.gate(grades, CONNECTION);
                    SqlExecutor.RowBatchHandler sink = inv.getArgument(6);
                    sink.onHeader(columns);
                    sink.onBatch(new ArrayList<>(List.<Object[]>of(new Object[] {"서울"})));
                    return new FederationSqlRunner.Streamed(columns, Map.of(), List.of(orders, grades),
                            "SELECT o.region FROM federation_orders o", List.of(), false, null);
                });

        AgentSqlService.Result result = agentSql().read(statement(FEDERATION, false), 0, 100, false);

        assertThat(result.rows().resolvedNames()).containsExactly(
                new SqlQueryResultDto.ResolvedName("TABLE", "Orders", "sales.t_order"),
                new SqlQueryResultDto.ResolvedName("COLUMN", "cust_id", "cust_no"),
                new SqlQueryResultDto.ResolvedName("TABLE", "Grades", "crm.t_grade"));
    }

    @Test
    void aColumnTracedToASensitiveSourceColumnIsMasked() throws Exception {
        AccessShaper shaper = mock(AccessShaper.class);
        when(shaper.userCatalog()).thenReturn(new SensitiveMasker.Catalog(Map.of("phone", MaskFormat.FULL),
                Set.of("phone", "region")));
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.of(shaper));
        splitInto(null, Map.of("region", "region", "phone", "phone"), new Object[] {"서울", "010-1234-5678"});

        AgentSqlService.Result result = agentSql().read(statement(FEDERATION, false), 0, 100, false);

        Object[] row = result.rows().rows().get(0);
        assertThat(row[0]).isEqualTo("서울");
        assertThat(String.valueOf(row[1])).isNotEqualTo("010-1234-5678");
    }

    @Test
    void aPieceTheAccessGateRefusesKeepsItsGrade() throws Exception {
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());
        executableFailure = new AccessRefusalException(AccessDenialGrade.ACCESS_COLUMN_DENIED, "denied");
        splitInto("SELECT cust_id, region, phone FROM Orders", Map.of(), new Object[] {"서울", "010-1234-5678"});

        assertThatThrownBy(() -> agentSql().read(statement(FEDERATION, false), 0, 100, false))
                .isInstanceOfSatisfying(AccessRefusalException.class,
                        e -> assertThat(e.getCode()).isEqualTo(AccessDenialGrade.ACCESS_COLUMN_DENIED));
    }

    // 바깥 문장의 실행 오류는 보관한 결과를 조립한 것과 같은 code·원문으로 쓴 쪽에 간다 — 서버 실패로 오면 고칠 곳을 잃는다.
    @Test
    void anAssemblyErrorOfTheSplitRunComesBackAsTheAssemblyRefusal() {
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());
        when(runner.prepare(FEDERATION, VERSION))
                .thenReturn(Optional.of(new FederationSqlRunner.Prepared(null, Map.of())));
        String engineError = "Binder Error: Referenced column \"no_such\" not found";
        when(runner.runStreaming(any(), any(), any(), anyString(), anyString(), any(), any()))
                .thenThrow(new FederationSqlRunner.AssemblyFailed("이 SQL 를 실행할 수 없습니다: " + engineError,
                        new FederationQueryExecutor.FederationException(
                                FederationQueryExecutor.FederationException.Kind.ASSEMBLY_FAILED, engineError)));

        assertThatThrownBy(() -> agentSql().read(statement(FEDERATION, false), 0, 100, false))
                .isInstanceOfSatisfying(AgentSqlService.Refusal.class, r -> {
                    assertThat(r.code()).isEqualTo(AgentSqlService.ASSEMBLY_FAILED);
                    assertThat(r.getMessage()).isEqualTo(engineError);
                });
    }

    @Test
    void anAssemblyReferenceToAColumnAPieceHidesComesBackAtTheColumnDeniedGrade() {
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());
        pieceRules = List.of(new AccessShaper.AppliedRule("orders", "column", "{{cols}}", "Orders", null));
        when(runner.prepare(FEDERATION, VERSION))
                .thenReturn(Optional.of(new FederationSqlRunner.Prepared(null, Map.of())));
        String engineError = "Binder Error: Table \"o\" does not have a column named \"phone\"";
        when(runner.runStreaming(any(), any(), any(), anyString(), anyString(), any(), any())).thenAnswer(inv -> {
            FederationSqlRunner.FragmentGate gate = inv.getArgument(5);
            gate.gate("SELECT cust_id, region FROM Orders", CONNECTION);
            throw new FederationSqlRunner.AssemblyFailed("이 SQL 를 실행할 수 없습니다: " + engineError,
                    new FederationQueryExecutor.FederationException(
                            FederationQueryExecutor.FederationException.Kind.ASSEMBLY_FAILED, engineError));
        });

        assertThatThrownBy(() -> agentSql().read(statement(FEDERATION, false), 0, 100, false))
                .isInstanceOfSatisfying(AgentSqlService.Refusal.class, r -> {
                    assertThat(r.code()).isEqualTo(AccessDenialGrade.ACCESS_COLUMN_DENIED);
                    assertThat(r.getMessage()).contains("'phone'").endsWith("DB 오류: " + engineError);
                });
    }

    @Test
    void aColumnThePieceHidesComesBackAtTheColumnDeniedGradeWhenItsDbReportsItMissing() {
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());
        hidePhone();
        refusePhoneIn("SELECT cust_id, region, phone FROM Orders");

        assertThatThrownBy(() -> agentSql().read(statement(FEDERATION, false), 0, 100, false))
                .isInstanceOfSatisfying(AgentSqlService.Refusal.class, r -> {
                    assertThat(r.code()).isEqualTo(AccessDenialGrade.ACCESS_COLUMN_DENIED);
                    assertThat(r.getMessage()).contains("'phone'").contains("DB 오류: ");
                });
    }

    @Test
    void aNameOnlyAnotherPieceHidesStaysTheDbFailureOfThePieceThatMisspeltIt() {
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());
        hidePhone();
        refusePhoneIn("SELECT cust_id, region FROM Orders", "SELECT cust_id, phone FROM Grades");

        assertThatThrownBy(() -> agentSql().read(statement(FEDERATION, false), 0, 100, false))
                .isInstanceOf(FederationSqlRunner.ExtractionRefused.class);
    }

    private void hidePhone() {
        AccessShaper.AppliedRule rule = new AccessShaper.AppliedRule("orders", "column", "cust_id, region", "Orders", null);
        pieceRules = List.of(rule);
        knownColumnLists = List.of(new AccessShaper.KnownColumnList(rule, Map.of("phone", "phone")));
    }

    /** 조각을 차례로 관문에 태우고 마지막 조각을 DB 가 "phone 이 없다" 로 거부한다. */
    private void refusePhoneIn(String... pieces) {
        when(runner.prepare(FEDERATION, VERSION))
                .thenReturn(Optional.of(new FederationSqlRunner.Prepared(null, Map.of())));
        String dbError = "ERROR: column \"phone\" does not exist";
        when(runner.runStreaming(any(), any(), any(), anyString(), anyString(), any(), any())).thenAnswer(inv -> {
            FederationSqlRunner.FragmentGate gate = inv.getArgument(5);
            for (String piece : pieces) {
                gate.gate(piece, CONNECTION);
            }
            throw new FederationSqlRunner.ExtractionRefused("이 SQL 를 실행할 수 없습니다: " + dbError,
                    new FederationQueryExecutor.FederationException(
                            FederationQueryExecutor.FederationException.Kind.EXTRACTION_FAILED, dbError));
        });
    }

    @Test
    void aFederationSqlIsNotKeptInTheSession() {
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());
        when(runner.prepare(FEDERATION, VERSION))
                .thenReturn(Optional.of(new FederationSqlRunner.Prepared(null, Map.of())));

        assertThatThrownBy(() -> agentSql().read(statement(FEDERATION, true), 0, 100, false))
                .isInstanceOfSatisfying(AgentSqlService.Refusal.class,
                        r -> assertThat(r.code()).isEqualTo(AgentSqlService.INVALID_ARGUMENT));
        assertThat(sentToDatabase).isEmpty();
    }

    @Test
    void aStatementThatCannotBeSplitRunsOnOneSourceAsBefore() {
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());
        String sql = "SELECT * FROM (SELECT n FROM t) x";
        when(runner.prepare(sql, VERSION)).thenThrow(new IllegalArgumentException("source 를 정할 수 없습니다"));

        agentSql().read(statement(sql, false), 0, 100, false);

        assertThat(sentToDatabase).hasSize(1);
    }

    @Test
    void aMixedSourceStatementThatCannotBeSplitIsRefusedWithWhyItCannotBeSplit() {
        mixedSources = true;
        String sql = "SELECT * FROM (SELECT n FROM t1) x JOIN t2 ON 1 = 1";
        when(runner.prepare(sql, VERSION)).thenThrow(new IllegalArgumentException("바깥 문장이 table 을 직접 읽습니다."));

        assertThatThrownBy(() -> agentSql().read(statement(sql, false), 0, 100, false))
                .hasMessageContaining("함께 읽을 수 없는")
                .hasMessageContaining("나눌 수 없습니다: 바깥 문장이 table 을 직접 읽습니다.");
        assertThat(sentToDatabase).isEmpty();
    }

    @Test
    void aMixedSourceRefusalWithoutASplitReasonStaysAsTheGateWroteIt() {
        mixedSources = true;
        String sql = "SELECT * FROM t1 JOIN t2 ON 1 = 1";

        assertThatThrownBy(() -> agentSql().read(statement(sql, false), 0, 100, false))
                .hasMessageContaining("함께 읽을 수 없는")
                .hasMessageNotContaining("나눌 수 없습니다");
    }

    // 나눠 돌면 추출이 고객 DB 로 나간 뒤 계산되지 않은 호출이 substrate 에서 엔진 오류로 끊긴다 — 질의 agent 와 같이 함수의 거절을 받는다.
    @Test
    void aFitCallOverPiecesOfTwoSourcesIsNotSplitAndGetsTheFunctionsRefusal() throws Exception {
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());
        String sql = "WITH a AS (SELECT age FROM products), b AS (SELECT moved FROM notes) "
                + "SELECT * FROM LOGISTIC_FIT((SELECT a.age, b.moved FROM a JOIN b ON a.age = b.moved), "
                + "y := 'moved', x := ['age'])";
        when(runner.prepare(sql, VERSION)).thenReturn(Optional.of(new FederationSqlRunner.Prepared(null, Map.of())));
        when(runner.runStreaming(any(), any(), any(), anyString(), anyString(), any(), any()))
                .thenThrow(new IllegalStateException("split"));

        assertThatThrownBy(() -> agentSql().read(statement(sql, false), 0, 100, false))
                .isInstanceOfSatisfying(AgentSqlService.Refusal.class,
                        r -> assertThat(r.code()).isEqualTo(AssemblyFunctionRefusal.NOT_STORED));
        assertThat(sentToDatabase).isEmpty();
    }

    /** 나눈 실행이 조각 하나를 관문에 태우고(pieceSql 이 null 이면 태우지 않는다) 조립 결과로 {@code row} 를 낸다. */
    private void splitInto(String pieceSql, Map<String, String> maskingTrace, Object[] row) throws Exception {
        when(runner.prepare(FEDERATION, VERSION))
                .thenReturn(Optional.of(new FederationSqlRunner.Prepared(null, Map.of())));
        List<ColumnHeader> columns = List.of(new ColumnHeader("region", ColumnType.VARCHAR),
                new ColumnHeader("phone", ColumnType.VARCHAR));
        when(runner.runStreaming(any(), eq(VERSION), eq(USER), anyString(), anyString(), any(), any()))
                .thenAnswer(inv -> {
                    FederationSqlRunner.FragmentGate gate = inv.getArgument(5);
                    if (pieceSql != null) {
                        gatedPieces.add(gate.gate(pieceSql, CONNECTION).sql().sql());
                    }
                    SqlExecutor.RowBatchHandler sink = inv.getArgument(6);
                    sink.onHeader(columns);
                    sink.onBatch(new ArrayList<>(List.<Object[]>of(row)));
                    return new FederationSqlRunner.Streamed(columns, maskingTrace,
                            List.of("SELECT cust_id, region, phone FROM orders", "SELECT cust_id, grade FROM grades"),
                            "SELECT o.region, o.phone FROM federation_orders o"
                                    + " JOIN federation_grades g ON o.cust_id = g.cust_id",
                            List.of(), false, streamedBreakdown);
                });
    }

    private AgentSqlService agentSql() {
        return new AgentSqlService(browse(), mock(SettingService.class), BeanProviders.absent(),
                mock(FederationQueryExecutor.class), mock(FederationSubstrate.class), mock(SqlSourceRouter.class),
                mock(ReverseCodeMappingApplier.class), shaping, mock(DocumentFunctionRunner.class),
                BeanProviders.of(runner), 30, Clock.systemUTC());
    }

    private static AgentSqlService.Statement statement(String sql, boolean load) {
        return AgentSqlService.Statement.of(CONNECTION, USER, VERSION, sql)
                .inScope(AgentSqlService.sessionScope("mcp", "s-1"), load, 8000);
    }

    private DbBrowseService browse() {
        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.rewrite(any())).thenAnswer(inv -> {
            String sql = ((SemanticSqlRequest) inv.getArgument(0)).sql();
            if (namesByPiece.containsKey(sql)) {
                return new SemanticSqlGateway.Rewritten(sql, null, List.of(), namesByPiece.get(sql),
                        Map.of(), Map.of(), Set.of("t"), null, null, null);
            }
            if (!mixedSources) {
                return ExecutableSqlFixtures.rewritten(sql, "t");
            }
            String reason = "한 번의 조회로 함께 읽을 수 없는 테이블이 섞였습니다.";
            return new SemanticSqlGateway.Rewritten(sql, reason, List.of(), List.of(), Map.of(), Map.of(),
                    Set.of(), null, new SqlSourceRouter.Route(null, List.of("t1", "t2"), reason), null);
        });
        when(semantic.toExecutable(any(), any())).thenAnswer(inv -> {
            if (executableFailure != null) {
                throw executableFailure;
            }
            String sql = ((SemanticSqlGateway.Rewritten) inv.getArgument(0)).sql();
            // 규칙은 Orders 의 것이다.
            List<AccessShaper.AppliedRule> rules = sql.contains("Orders") ? pieceRules : List.of();
            return ExecutableSqlFixtures.executable(sql, !rules.isEmpty(), rules,
                    rules.isEmpty() ? List.of() : knownColumnLists);
        });
        when(semantic.resolveVersionId(any())).thenReturn(1L);

        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any())).thenAnswer(inv -> {
            sentToDatabase.add(inv.getArgument(0).toString());
            SqlExecutor.RowBatchHandler sink = inv.getArgument(5);
            sink.onHeader(List.of(new ColumnHeader("n", ColumnType.INTEGER)));
            return false;
        });

        return new DbBrowseService(mock(DbSourceService.class), mock(UniverseSourceViewService.class),
                mock(SettingService.class), mock(InformationSchemaService.class), executor,
                semantic, mock(PhysicalSqlGateway.class), mock(TableRemarkService.class), shaping,
                mock(ReverseCodeMappingApplier.class));
    }
}
