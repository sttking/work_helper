package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.workspace.TokenEstimator;
import com.daquv.quvi.service.dbbrowse.AgentSqlServiceFixtures;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.dbbrowse.TableRemarkService;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlRequest;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — agent 의 ExecuteSql 은 session 의 Semantic Layer version 위에서, 문장이 짚은 model 의 DB Source 로
 *          옮겨 갈 수 있게 해석된다. 이어 읽기는 앞서 실행한 그 문장을 넘긴 offset 자리부터 다시 읽고, Query Scope 가 없는
 *          state 의 보관(load)과 분석 함수(LINEAR_FIT 등)는 실행 없이 거부된다. 0행 결과는 정상 결과임과 다음 한 걸음을
 *          notice 로 말한다.
 *
 * <p>단언은 값의 흐름이다 — 관문에 도착한 version·소스 이동 여부, DB 에 나간 문장과 offset.
 *
 * Rule: FED-C7
 */
class ExecuteSqlContinuationTest {

    // 모델이 읽는 tool 결과 문장은 배포마다 한 벌인 영어다.
    private static final String HANGUL = "[가-힣]";
    private static final long BRANCH = 42L;
    private static final String USER = "u-operator";
    private static final String SQL = "SELECT n FROM t";
    private static final int TOTAL_ROWS = 3_000;
    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).databaseName("db").build();

    private final List<SemanticSqlRequest> gated = new ArrayList<>();
    private final List<String> sentSql = new ArrayList<>();
    private final List<Integer> sentOffsets = new ArrayList<>();
    private int totalRows = TOTAL_ROWS;
    private final ExecuteSqlHandler handler = new ExecuteSqlHandler(AgentSqlServiceFixtures.over(service()),
            userId -> CONNECTION, new ReadBudget(1024, TokenEstimator.fixed(1)));

    @Test
    void resolvesOnTheSessionBranchAndMayMoveToTheTablesSource() throws Exception {
        AgentState state = state();

        JsonNode first = call(state, Map.of("sql", SQL));

        assertThat(gated).extracting(SemanticSqlRequest::versionId).containsExactly(BRANCH);
        assertThat(gated).extracting(SemanticSqlRequest::followsSource).containsExactly(true);
        assertThat(first.path("success").asBoolean()).isTrue();
        assertThat(first.path("data").path("rows").get(0).get(0).asInt()).isZero();
    }

    @Test
    void continuationRereadsTheSameStatementFromTheGivenOffset() throws Exception {
        AgentState state = state();
        JsonNode first = call(state, Map.of("sql", SQL));
        int resultIndex = first.path("data").path("resultIndex").asInt();
        int next = first.path("data").path("nextOffset").asInt();
        assertThat(next).isPositive();
        assertThat(first.path("data").path("notice").asText()).doesNotContainPattern(HANGUL);

        JsonNode second = call(state, Map.of("resultIndex", resultIndex, "offset", next));

        assertThat(sentOffsets).containsExactly(0, next);
        assertThat(sentSql).hasSize(2).allSatisfy(sent -> assertThat(sent).contains(SQL));
        assertThat(second.path("data").path("rows").get(0).get(0).asInt()).isEqualTo(next);
    }

    @Test
    void zeroRowsSaysItIsAValidResultAndWhatToDoNext() throws Exception {
        totalRows = 0;

        JsonNode data = call(state(), Map.of("sql", SQL)).path("data");

        assertThat(data.path("rows")).isEmpty();
        assertThat(data.path("notice").asText()).contains("정상 결과", "같은 SQL 을 다시 보내지 않습니다");
    }

    @Test
    void nonEmptyResultCarriesNoZeroRowNotice() throws Exception {
        totalRows = 3;

        JsonNode data = call(state(), Map.of("sql", SQL)).path("data");

        assertThat(data.has("notice")).isFalse();
    }

    @Test
    void loadWithoutAQueryScopeIsRefusedWithoutRunning() throws Exception {
        JsonNode response = call(state(), Map.of("sql", SQL, "load", true));

        assertThat(response.path("success").asBoolean()).isFalse();
        assertThat(response.toString()).doesNotContainPattern(HANGUL);
        assertThat(gated).isEmpty();
        assertThat(sentSql).isEmpty();
    }

    @Test
    void fitFunctionWithoutAQueryScopeIsRefusedWithoutRunning() throws Exception {
        JsonNode response = call(state(), Map.of("sql",
                "SELECT * FROM LINEAR_FIT((SELECT y, t FROM s), y := 'y', x := ['t'])"));

        assertThat(response.path("success").asBoolean()).isFalse();
        assertThat(response.toString()).contains("cannot run here").doesNotContain("AskData").doesNotContainPattern(HANGUL);
        assertThat(gated).isEmpty();
        assertThat(sentSql).isEmpty();
    }

    @Test
    void fitFunctionNameInsideAStringStillRuns() throws Exception {
        JsonNode response = call(state(), Map.of("sql", "SELECT 'LINEAR_FIT(x)' AS note FROM t"));

        assertThat(response.path("success").asBoolean()).isTrue();
        assertThat(sentSql).hasSize(1);
    }

    private JsonNode call(AgentState state, Map<String, Object> args) throws Exception {
        return JsonMappers.DEFAULT.readTree(whenSuccess("ExecuteSql", handler.execute(state, "ExecuteSql", args)));
    }

    private static AgentState state() {
        AgentState state = new AgentState();
        state.setUserId(USER);
        state.setVersionId(BRANCH);
        return state;
    }

    private DbBrowseService service() {
        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.rewrite(any())).thenAnswer(inv -> {
            gated.add(inv.getArgument(0));
            return ExecutableSqlFixtures.rewritten(SQL);
        });
        when(semantic.toExecutable(any(), any())).thenReturn(ExecutableSqlFixtures.executable(SQL));
        when(semantic.resolveVersionId(any())).thenReturn(BRANCH);

        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any())).thenAnswer(inv -> {
            ExecutableSql sql = inv.getArgument(0);
            SqlExecutor.BoundedRead spec = inv.getArgument(2);
            SqlExecutor.RowBatchHandler sink = inv.getArgument(5);
            int offset = skipped(sql, spec);
            sentSql.add(sql.sql());
            sentOffsets.add(offset);
            sink.onHeader(List.of(new ColumnHeader("n", ColumnType.INTEGER)));
            int end = Math.min(totalRows, offset + spec.maxRows());
            List<Object[]> rows = new ArrayList<>();
            for (int i = offset; i < end; i++) {
                rows.add(new Object[] {i});
            }
            sink.onBatch(rows);
            return end < totalRows;
        });

        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());

        return new DbBrowseService(mock(DbSourceService.class), mock(UniverseSourceViewService.class),
                mock(SettingService.class), mock(InformationSchemaService.class), executor,
                semantic, mock(PhysicalSqlGateway.class), mock(TableRemarkService.class), shaping,
                mock(ReverseCodeMappingApplier.class));
    }

    // 건너뛰기는 문장 끝의 창(LIMIT … OFFSET n)이나 드라이버(BoundedRead.offset) 어느 쪽에든 실린다.
    private static int skipped(ExecutableSql sql, SqlExecutor.BoundedRead spec) {
        Matcher window = Pattern.compile("\\bOFFSET (\\d+)").matcher(sql.sql());
        return spec.offset() + (window.find() ? Integer.parseInt(window.group(1)) : 0);
    }
}
