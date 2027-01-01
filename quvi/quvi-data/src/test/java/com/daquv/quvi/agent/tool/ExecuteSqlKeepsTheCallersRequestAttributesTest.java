package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.service.workspace.TokenEstimator;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.dbbrowse.AgentSqlServiceFixtures;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.dbbrowse.TableRemarkService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — agent·MCP 의 ExecuteSql 이 실어 온 Request Attribute 를 세운 뒤 지워, 같은 스레드에서 이어지는
 * 일이 실행한 사람의 속성을 잃었다.
 *
 * <p>잠그는 주장: state 가 속성을 들고 있으면 실행은 그 속성으로 돌고 끝나면(실패해도) 부른 스레드의 값으로 돌아간다.
 * state 가 비었으면 부른 스레드의 속성으로 돌고 그 값은 그대로 남는다.
 */
class ExecuteSqlKeepsTheCallersRequestAttributesTest {

    private static final RequestAttributes CALLER = RequestAttributes.of(Map.of("dept", "caller"));
    private static final RequestAttributes CARRIED = RequestAttributes.of(Map.of("dept", "carried"));
    private static final DbSource CONNECTION = DbSource.builder()
            .id(7L).dbType(DbType.POSTGRESQL).databaseName("db").build();

    private final List<RequestAttributes> attributesDuringRun = new ArrayList<>();

    @AfterEach
    void tearDown() {
        RequestAttributeContext.clear();
    }

    @Test
    void carriedAttributesApplyDuringTheRunAndTheCallersValueComesBack() throws Exception {
        AgentState state = state();
        state.agentContext().setRequestAttributes(CARRIED);
        RequestAttributeContext.set(CALLER);

        run(state);

        assertThat(attributesDuringRun).singleElement().isSameAs(CARRIED);
        assertThat(RequestAttributeContext.current()).isSameAs(CALLER);
    }

    @Test
    void emptyStateLeavesTheCallersAttributesInPlace() throws Exception {
        RequestAttributeContext.set(CALLER);

        run(state());

        assertThat(attributesDuringRun).singleElement().isSameAs(CALLER);
        assertThat(RequestAttributeContext.current()).isSameAs(CALLER);
    }

    private static AgentState state() {
        AgentState state = new AgentState();
        state.setUserId("u-operator");
        return state;
    }

    private void run(AgentState state) throws Exception {
        ExecuteSqlHandler handler = new ExecuteSqlHandler(AgentSqlServiceFixtures.over(browse()),
                userId -> CONNECTION, new ReadBudget(1024, TokenEstimator.fixed(1)));
        whenSuccess("ExecuteSql", handler.execute(state, "ExecuteSql", Map.of("sql", "SELECT 1")));
    }

    private DbBrowseService browse() {
        SemanticSqlGateway semantic = mock(SemanticSqlGateway.class);
        when(semantic.rewrite(any())).thenReturn(ExecutableSqlFixtures.rewritten("SELECT 1", "orders"));
        when(semantic.toExecutable(any(), any())).thenReturn(new SemanticSqlGateway.Executable(
                ExecutableSqlFixtures.of("SELECT 1"), null, false, null, List.of(), false, false, List.of(),
                List.of(), List.of(), Set.of(), "SELECT 1", List.of()));

        // 실행이 어느 속성으로 도는지 보려고 DB 로 나가는 자리에서 잡고, 실패로 끝낸다.
        SqlExecutor executor = mock(SqlExecutor.class);
        when(executor.streamBounded(any(), any(), any(), anyString(), anyString(), any(), any())).thenAnswer(inv -> {
            attributesDuringRun.add(RequestAttributeContext.current());
            throw new StatementRefusedException("rejected", new SQLException("rejected"));
        });

        AccessShapingService shaping = mock(AccessShapingService.class);
        when(shaping.shaperForConnection(any(), anyString())).thenReturn(Optional.empty());

        return new DbBrowseService(mock(DbSourceService.class), mock(UniverseSourceViewService.class),
                mock(SettingService.class), mock(InformationSchemaService.class), executor,
                semantic, mock(PhysicalSqlGateway.class), mock(TableRemarkService.class), shaping,
                mock(ReverseCodeMappingApplier.class));
    }
}
