package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.fixture.BeanProviders;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.document.DocumentFunctionRunner;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.FederationSubstrate;
import com.daquv.quvi.service.federation.LoadLineageRegistry;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlRequest;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.SqlReadOnlyGuard;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 세션의 Query Scope 에 보관한 결과는 그것을 보관한 신원(사람·Universe·Request Attributes) 아래에서만
 * 읽힌다. 같은 세션이라도 Request Attributes 나 Universe 가 다른 호출은 앞 신원의 Access Rule 로 걸러 보관한 행을 조립으로
 * 읽지 못하고 — 그 신원의 Query Scope 에 없는 보관 이름이라 고객 DB 에도 닿지 않고 거절된다 — 같은 신원으로 돌아오면 다시 읽는다.
 *
 * Rule: FED-C7
 */
class AgentSqlKeptResultIdentityTest {

    private static final String USER = "u-operator";
    private static final String SESSION = AgentSqlService.sessionScope("mcp", "s-1");
    private static final String LOAD = "federation_orders";
    private static final String READ_KEPT = "SELECT dept FROM " + LOAD;
    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).databaseName("db").build();
    private static final RequestAttributes DEPT_A = RequestAttributes.of(Map.of("dept", "A"));
    private static final RequestAttributes DEPT_B = RequestAttributes.of(Map.of("dept", "B"));

    private final List<String> sentToDatabase = new ArrayList<>();
    private final FederationSubstrate substrate = new FederationSubstrate(new LoadLineageRegistry());
    private final FederationQueryExecutor federation = mock(FederationQueryExecutor.class);
    private final SettingService settings = mock(SettingService.class);
    private final AgentSqlService agentSql = new AgentSqlService(browse(), settings, BeanProviders.absent(),
            federation, substrate, mock(SqlSourceRouter.class), mock(ReverseCodeMappingApplier.class), shaping(),
            mock(DocumentFunctionRunner.class), BeanProviders.absent(), 30, Clock.systemUTC());

    AgentSqlKeptResultIdentityTest() {
        when(settings.universeIdOf(USER)).thenReturn(3L);
        when(federation.deriveLoadName(anyString(), any(), any())).thenReturn(LOAD);
        // 추출은 그 호출의 신원으로 걸러진 행 하나를 넘겨받은 Query Scope 에 보관한다 — 행 값이 곧 보관한 신원이다.
        when(federation.extractAndLoad(anyString(), any(), any(), any(), any(), any(), any(), any())).thenAnswer(inv -> {
            String scope = inv.getArgument(0);
            List<ColumnHeader> header = List.of(new ColumnHeader("dept", ColumnType.VARCHAR));
            Object[] row = {RequestAttributeContext.current().values("dept").get(0)};
            substrate.materialize(scope, LOAD, new SqlResult(header, List.<Object[]>of(row)));
            SqlExecutor.RowBatchHandler view = inv.getArgument(7);
            view.onHeader(header);
            view.onBatch(new ArrayList<>(List.<Object[]>of(row)));
            return new FederationQueryExecutor.LoadedSlice(LOAD, header, 1, true, null);
        });
        when(federation.analyzeAssembly(USER, READ_KEPT))
                .thenReturn(new FederationQueryExecutor.AssemblyPlan(Set.of(LOAD), Map.of()));
        when(federation.checkAssemblyReadOnly(USER, READ_KEPT))
                .thenReturn(new SqlReadOnlyGuard.Verdict(null, true, List.of()));
        when(federation.assembleStreaming(anyString(), anyString(), any()))
                .thenAnswer(inv -> substrate.queryStreaming(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2)));
    }

    @AfterEach
    void shutdown() {
        substrate.shutdown();
    }

    @Test
    void aCallUnderOtherRequestAttributesCannotReadWhatTheFirstKeptButTheSameAttributesStillCan() {
        RequestAttributeContext.supplyWith(DEPT_A, () -> agentSql.read(statement("SELECT dept FROM orders", true),
                0, 100, false));

        assertThatThrownBy(() -> RequestAttributeContext.supplyWith(DEPT_B, () -> agentSql.read(
                statement(READ_KEPT, false), 0, 100, false)))
                .as("rows kept under dept=A read under dept=B")
                .isInstanceOfSatisfying(AgentSqlService.Refusal.class,
                        r -> assertThat(r.code()).isEqualTo(AgentSqlService.STORED_NAME_MISSING));
        assertThat(sentToDatabase).as("the read under dept=B does not reach the source DB").isEmpty();

        AgentSqlService.Result underA = RequestAttributeContext.supplyWith(DEPT_A, () -> agentSql.read(
                statement(READ_KEPT, false), 0, 100, false));
        assertThat(underA.rows().rows()).extracting(r -> r[0]).containsExactly("A");
        assertThat(sentToDatabase).isEmpty();
    }

    @Test
    void aCallInAnotherUniverseCannotReadWhatTheFirstKept() {
        RequestAttributeContext.supplyWith(DEPT_A, () -> agentSql.read(statement("SELECT dept FROM orders", true),
                0, 100, false));
        when(settings.universeIdOf(USER)).thenReturn(4L);

        assertThatThrownBy(() -> RequestAttributeContext.supplyWith(DEPT_A, () -> agentSql.read(
                statement(READ_KEPT, false), 0, 100, false)))
                .isInstanceOfSatisfying(AgentSqlService.Refusal.class,
                        r -> assertThat(r.code()).isEqualTo(AgentSqlService.STORED_NAME_MISSING));
        assertThat(sentToDatabase).isEmpty();
    }

    private static AgentSqlService.Statement statement(String sql, boolean load) {
        return AgentSqlService.Statement.of(CONNECTION, USER, null, sql).inScope(SESSION, load, 8000);
    }

    private static AccessShapingService shaping() {
        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());
        return shaping;
    }

    private DbBrowseService browse() {
        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.rewrite(any())).thenAnswer(inv -> ExecutableSqlFixtures.rewritten(
                ((SemanticSqlRequest) inv.getArgument(0)).sql(), "orders"));
        when(semantic.toExecutable(any(), any())).thenAnswer(inv -> ExecutableSqlFixtures.executable(
                ((SemanticSqlGateway.Rewritten) inv.getArgument(0)).sql()));
        when(semantic.resolveVersionId(any())).thenReturn(1L);

        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any())).thenAnswer(inv -> {
            sentToDatabase.add(inv.getArgument(0).toString());
            SqlExecutor.RowBatchHandler sink = inv.getArgument(5);
            sink.onHeader(List.of(new ColumnHeader("dept", ColumnType.VARCHAR)));
            return false;
        });

        return new DbBrowseService(mock(DbSourceService.class), mock(UniverseSourceViewService.class),
                mock(SettingService.class), mock(InformationSchemaService.class), executor,
                semantic, mock(PhysicalSqlGateway.class), mock(TableRemarkService.class), shaping(),
                mock(ReverseCodeMappingApplier.class));
    }
}
