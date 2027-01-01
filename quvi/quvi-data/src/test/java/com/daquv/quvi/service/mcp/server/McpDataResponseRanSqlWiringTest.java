package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.service.inquirypurpose.InquiryPurposeGate;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.dto.dbbrowse.SqlQueryResultDto;
import com.daquv.quvi.dto.dbbrowse.TablePreviewDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.dto.tool.ToolDefinition;
import com.daquv.quvi.service.dbbrowse.AgentSqlService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.agent.QuviRuntimeConfigurationProvider;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.agent.AgentStepConfig;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 데이터 표면의 {@code MakeDataResponse} 는 그 session 에서 {@code ExecuteSql} 이 돌린 SQL 만 표로
 * 받는다. 숫자를 손으로 적은 SELECT 는 확인된 값의 card 가 되지 않는다.
 */
class McpDataResponseRanSqlWiringTest {

    private static final String USER = "u1";
    private static final String SQL = "SELECT amount FROM t";

    private McpDataPlaneService service;
    private final McpSession session = new McpSession("s1", McpSurface.DATA, USER, 1L, System.currentTimeMillis());

    @BeforeEach
    void setUp() {
        AgentSqlService agentSql = mock(AgentSqlService.class);
        when(agentSql.read(any(), eq(0), anyInt(), eq(true))).thenReturn(new AgentSqlService.Result(new SqlQueryResultDto(
                List.of(new TablePreviewDto.PreviewColumn("amount", "DECIMAL", true, null, null, null, null)),
                List.<Object[]>of(new Object[]{new BigDecimal("1.50")}, new Object[]{new BigDecimal("2.50")}),
                false, false, null, null, null), null));
        DbSourceService connections = mock(DbSourceService.class);
        when(connections.defaultDbSourceForTurn(USER)).thenReturn(Optional.of(DbSource.builder().id(1L).build()));
        McpDataResponseTool tool = new McpDataResponseTool(agentSql, connections, JsonMappers.DEFAULT, 1000);

        ToolPolicyService policy = mock(ToolPolicyService.class);
        when(policy.forSurface(McpSurface.DATA.getServerName())).thenReturn((user, name) -> ToolCallGate.Decision.ALLOW);
        QuviRuntimeConfigurationProvider configProvider = mock(QuviRuntimeConfigurationProvider.class);
        when(configProvider.buildToolSurfaceConfiguration(eq(USER), isNull(), any())).thenReturn(
                QuviRuntimeConfiguration.builder().agentSteps(List.of(AgentStepConfig.builder()
                        .nodeType(NodeType.SQL_AGENT)
                        .toolDefinitions(List.of(ToolDefinition.builder().name("ExecuteSql").build()))
                        .build())).build());
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(USER)).thenReturn(null);
        service = new McpDataPlaneService(configProvider, null, settings, null, policy, JsonMappers.DEFAULT, tool, mock(AuditLogService.class), InquiryPurposeGate.OPEN);
    }

    private JsonNode makeDataResponse(String sql) {
        return service.callTool(session, USER, McpDataPlaneService.TOOL_MAKE_DATA_RESPONSE,
                Map.of("template", "합계 {table1['amount'].sum():.2f}", "tables", List.of(Map.of("sql", sql))),
                true, USER);
    }

    @Test
    void aSelectNothingRanInTheSessionIsRefused() {
        session.dataState().recordExecutedSql(SQL);

        JsonNode result = makeDataResponse("SELECT 151 AS amount");

        assertThat(result.path("isError").asBoolean()).isTrue();
    }

    @Test
    void theSqlExecuteSqlRanInTheSessionIsFilled() {
        session.dataState().recordExecutedSql(SQL);

        assertThat(makeDataResponse(SQL).path("structuredContent").path("text").asText()).isEqualTo("합계 4.00");
    }
}
