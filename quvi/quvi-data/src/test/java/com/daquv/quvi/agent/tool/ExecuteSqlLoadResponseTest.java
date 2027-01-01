package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.dbbrowse.SqlQueryResultDto;
import com.daquv.quvi.dto.dbbrowse.TablePreviewDto.PreviewColumn;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.workspace.TokenEstimator;
import com.daquv.quvi.service.dbbrowse.AgentSqlService;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 질의 agent 밖의 ExecuteSql 도 보관한 추출의 응답에 보관 이름·스키마와 함께 추출한 전체 행 수를 싣는다.
 * 응답의 rows 가 한 page 에서 끊겨도 그 수는 page 가 아니라 추출 전체의 것이다.
 *
 * Rule: FED-C4
 */
class ExecuteSqlLoadResponseTest {

    private static final long EXTRACTED_ROWS = 5_000;

    @Test
    void aLoadedExtractionCarriesItsExactRowCountEvenWhenTheRowsArePaged() throws Exception {
        List<Object[]> page = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            page.add(new Object[] {"row-" + i});
        }
        AgentSqlService agentSql = mock(AgentSqlService.class);
        when(agentSql.read(any(), anyInt(), anyInt(), anyBoolean())).thenReturn(new AgentSqlService.Result(
                new SqlQueryResultDto(List.of(new PreviewColumn("name", "VARCHAR", false, null, null, null, null)), page, true, false, null,
                        null, List.of()),
                new AgentSqlService.Load("orders", List.of(Map.of("name", "name", "type", "VARCHAR")), List.of(),
                        EXTRACTED_ROWS, null)));
        ExecuteSqlHandler handler = new ExecuteSqlHandler(agentSql,
                userId -> DbSource.builder().id(1L).build(), new ReadBudget(1024, TokenEstimator.fixed(1)));
        AgentState state = new AgentState();
        state.setUserId("op");

        JsonNode data = JsonMappers.DEFAULT.readTree(whenSuccess("ExecuteSql", handler.execute(state, "ExecuteSql",
                Map.of("sql", "SELECT name FROM orders", "load", true)))).path("data");

        assertThat(data.path("loadedTable").asText()).isEqualTo("orders");
        assertThat(data.path("rows").size()).isLessThan(page.size());
        assertThat(data.path("rowCount").asLong()).isEqualTo(EXTRACTED_ROWS);
    }
}
