package com.daquv.quvi.service.toolpolicy;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.McpUserGrantRepository;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.mcp.McpToolRegistry;
import com.daquv.quvi.service.agent.MainWiring;
import com.daquv.quvi.service.mcp.server.McpSurface;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-11-09 (#3004): MCP Gateway 가 데이터 표면의 조회(MakeDataResponse·ListTables·ExecuteSql·
 * CallDataEndpoint·ListDataEndpoints)를 조작으로 보여, 운영자가 Tool Policy 를 정할 때 그것들을 조회로 거를 수 없었다.
 */
class McpGatewayDataSurfaceKindIncidentTest {

    private static final String DATA = McpSurface.DATA.getServerName() + ToolPolicyService.SURFACE_SEPARATOR;

    @Test
    void dataSurfaceReadsAreNotOperations_andItsWritesAre() {
        ToolPolicyService policies = mock(ToolPolicyService.class);
        when(policies.read()).thenReturn(new ToolPolicyService.Document(true, Map.of()));
        McpGatewayService gateway = new McpGatewayService(policies, mock(ToolMainRepository.class),
                mock(LayerVersionRepository.class), mock(McpToolRegistry.class), mock(RemoteMcpServerRepository.class),
                mock(McpUserGrantRepository.class), everyToolOnTheAgent());

        Map<String, Boolean> operation = gateway.toolPolicies().tools().stream()
                .filter(t -> t.name().startsWith(DATA))
                .collect(Collectors.toMap(t -> t.name().substring(DATA.length()), McpGatewayService.ToolRow::operation));

        assertThat(operation).containsEntry("MakeDataResponse", false)
                .containsEntry("ListTables", false)
                .containsEntry("ExecuteSql", false)
                .containsEntry("CallDataEndpoint", false)
                .containsEntry("ListDataEndpoints", false)
                .containsEntry("CreateDataEndpoint", true)
                .containsEntry("UpdateDataEndpoint", true)
                .containsEntry("DeleteDataEndpoint", true)
                .containsEntry("SendNotification", true);
    }

    @Test
    void removingAToolWithoutPolicyIsNotFound_notSuccess() {
        ToolPolicyService policies = mock(ToolPolicyService.class);
        when(policies.read()).thenReturn(new ToolPolicyService.Document(true, Map.of()));
        McpGatewayService gateway = new McpGatewayService(policies, mock(ToolMainRepository.class),
                mock(LayerVersionRepository.class), mock(McpToolRegistry.class), mock(RemoteMcpServerRepository.class),
                mock(McpUserGrantRepository.class), everyToolOnTheAgent());

        assertThatThrownBy(() -> gateway.remove("NoSuchTool")).isInstanceOf(BusinessException.class);
    }

    private static MainWiring everyToolOnTheAgent() {
        MainWiring wiring = mock(MainWiring.class);
        when(wiring.carriedOnAnyMain()).thenReturn(name -> true);
        return wiring;
    }
}
