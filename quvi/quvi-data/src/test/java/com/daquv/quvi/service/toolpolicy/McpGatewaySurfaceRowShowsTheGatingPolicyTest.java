package com.daquv.quvi.service.toolpolicy;

import com.daquv.quvi.agent.tool.settings.McpGatewayToolPoliciesSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingEdit;
import com.daquv.quvi.agent.tool.settings.SettingRefusal;
import com.daquv.quvi.agent.tool.settings.SettingScope;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.McpUserGrantRepository;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.mcp.McpToolRegistry;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.agent.MainWiring;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a surface's call follows the surface policy and, when there is none, the policy of the tool's
 * own name; MCP Gateway and the agent's setting cards show a surface row with no policy as following that tool policy,
 * and as following the deployment default only when the tool has none either.
 *
 * Rule: MSF-ID8
 */
class McpGatewaySurfaceRowShowsTheGatingPolicyTest {

    private static final String SQL = "ExecuteSql";
    private static final String SURFACE_SQL = McpSurface.DATA.getServerName() + ToolPolicyService.SURFACE_SEPARATOR + SQL;
    private static final String SURFACE_TABLES = McpSurface.DATA.getServerName() + ToolPolicyService.SURFACE_SEPARATOR
            + "ListTables";
    private static final ToolPolicyService.Policy ADMINS_ONLY =
            new ToolPolicyService.Policy(List.of("SYSTEM_ADMIN"), List.of(), List.of(), null);
    private static final SettingScope SCOPE = new SettingScope("admin", 1L, 1L);

    @Test
    void surfaceRowWithoutItsOwnPolicyCarriesTheToolPolicy() {
        McpGatewayService gateway = gateway(new ToolPolicyService.Document(true, Map.of(SQL, ADMINS_ONLY)));

        McpGatewayService.ToolRow row = row(gateway, SURFACE_SQL);
        assertThat(row.policy()).isNull();
        assertThat(row.inheritedFrom()).isEqualTo(SQL);
        assertThat(row.inherited()).isEqualTo(ADMINS_ONLY);
        // tool 이름의 정책 줄은 무엇도 물려받지 않는다.
        assertThat(row(gateway, SQL).inheritedFrom()).isNull();
    }

    @Test
    void settingCardsNameTheToolPolicy_notTheDefault() {
        McpGatewayToolPoliciesSettingArea area = new McpGatewayToolPoliciesSettingArea(
                gateway(new ToolPolicyService.Document(true, Map.of(SQL, ADMINS_ONLY))));

        assertThatThrownBy(() -> area.plan(SCOPE, new SettingEdit(SettingEdit.DELETE, SURFACE_SQL, Map.of())))
                .isInstanceOf(SettingRefusal.class)
                .hasMessageContaining("the Tool Policy of " + SQL + " (roles SYSTEM_ADMIN)")
                .hasMessageNotContaining("the default");
        // 조건 없는 표면 정책을 두면 관리자만 부르던 표면의 tool 이 누구에게나 열린다 — 전의 값이 기본값("누구나")이면 바뀌는 게 없어 보인다.
        assertThat(area.plan(SCOPE, new SettingEdit(SettingEdit.UPDATE, SURFACE_SQL, Map.of("roles", List.of())))
                .changes()).singleElement().satisfies(c -> {
                    assertThat(c.from()).isEqualTo("(none) follows the Tool Policy of " + SQL + " — roles (System Admin)");
                    assertThat(c.to()).isEqualTo("anyone may call it");
                });
    }

    @Test
    void showingAHiddenToolAgainSaysItReturnsToTheToolPolicy() {
        ToolPolicyService.Policy hidden = new ToolPolicyService.Policy(List.of(), List.of(), List.of(), null, true);
        McpGatewayToolPoliciesSettingArea area = new McpGatewayToolPoliciesSettingArea(
                gateway(new ToolPolicyService.Document(true, Map.of(SQL, ADMINS_ONLY, SURFACE_SQL, hidden))));

        assertThat(area.plan(SCOPE, new SettingEdit(SettingEdit.UPDATE, SURFACE_SQL, Map.of("hidden", false))).effect().english())
                .startsWith("Showing it again removes the policy that hiding made, so the tool again follows the "
                        + "Tool Policy of " + SQL + " — roles (System Admin).");
    }

    @Test
    void defaultIsShownOnlyWhenTheToolHasNoPolicyEither() {
        McpGatewayService gateway = gateway(new ToolPolicyService.Document(false, Map.of()));
        assertThat(row(gateway, SURFACE_TABLES).inherited()).isNull();

        McpGatewayToolPoliciesSettingArea area = new McpGatewayToolPoliciesSettingArea(gateway);
        assertThatThrownBy(() -> area.plan(SCOPE, new SettingEdit(SettingEdit.DELETE, SURFACE_TABLES, Map.of())))
                .isInstanceOf(SettingRefusal.class)
                .hasMessageContaining("the default (no one may call it)");
    }

    private static McpGatewayService.ToolRow row(McpGatewayService gateway, String name) {
        return gateway.toolPolicies().tools().stream().filter(t -> t.name().equals(name)).findFirst().orElseThrow();
    }

    private static McpGatewayService gateway(ToolPolicyService.Document doc) {
        ToolPolicyService policies = mock(ToolPolicyService.class);
        when(policies.read()).thenReturn(doc);
        MainWiring wiring = mock(MainWiring.class);
        when(wiring.carriedOnAnyMain()).thenReturn(name -> true);
        return new McpGatewayService(policies, mock(ToolMainRepository.class), mock(LayerVersionRepository.class),
                mock(McpToolRegistry.class), mock(RemoteMcpServerRepository.class), mock(McpUserGrantRepository.class),
                wiring);
    }
}
