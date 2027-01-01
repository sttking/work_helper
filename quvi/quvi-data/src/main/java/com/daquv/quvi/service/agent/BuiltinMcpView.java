package com.daquv.quvi.service.agent;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

import com.daquv.quvi.service.mcp.server.McpDataEndpointCatalog;
import com.daquv.quvi.service.mcp.server.McpDataPlaneService;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;

/**
 * Orchestrator node 가 쓰는 QUVI 내장 MCP Server 한 표면을 편집 화면이 비추는 모양 — 보기만 하는 행이다.
 *
 * <p>계약: 이 값은 배선이 아니다. node 에 저장되지 않고 고칠 자리도 없다 — 누가 어떤 tool 을 부를 수 있는지는 MCP Gateway 의
 * Tool Policy 가 정한다. {@code tools} 는 이 서버가 그 Universe·Version 에서 내는 tool 가운데 Orchestrator 가 쓰는 전체이지 한
 * 사람에게 보이는 것이 아니다 — 운영자가 표면에서 숨긴 tool 은 Orchestrator 도 받지 못하므로 들지 않는다.
 *
 * @param name 표면의 서버 이름({@code quvi-data}) — Gateway 의 표면 정책 접두사와 같다
 * @param purpose 화면이 설명 문구를 고르는 키 — {@link #PURPOSE_DATA}
 * @param policyCount 이 서버의 tool 에 걸린 Tool Policy 수 — tool 이름 정책과 표면 정책({@code quvi-data:<tool>})을 함께 센다
 * @param defaultAllow 정책 없는 tool 을 배포가 허용하는가
 */
public record BuiltinMcpView(String name, String purpose, List<String> tools, int policyCount, boolean defaultAllow) {

    public static final String PURPOSE_DATA = "data";

    public static List<BuiltinMcpView> of(ToolPolicyService.Document policies, Collection<String> sqlAgentTools,
                                          boolean recipients) {
        List<String> dataTools = McpDataPlaneService.catalogInOrder(sqlAgentTools, recipients).stream()
                .filter(t -> !McpDataPlaneService.hiddenFromOrchestrator(t)).toList();
        return List.of(view(McpSurface.DATA, PURPOSE_DATA, dataTools, policies));
    }

    private static BuiltinMcpView view(McpSurface surface, String purpose, List<String> tools,
                                       ToolPolicyService.Document policies) {
        String surfacePrefix = (surface.getServerName() + ToolPolicyService.SURFACE_SEPARATOR).toLowerCase(Locale.ROOT);
        // 숨김은 표면 정책 이름에서만 뜻이 있다 — 숨긴 tool 도 걸린 정책 수에는 그대로 센다
        List<String> offered = tools.stream().filter(t -> {
            ToolPolicyService.Policy policy = policies.policyOf(surfacePrefix + McpDataEndpointCatalog.policyToolOf(t));
            return policy == null || !policy.hidden();
        }).toList();
        Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        names.addAll(tools);
        int count = 0;
        for (String key : policies.tools().keySet()) {
            String tool = key.toLowerCase(Locale.ROOT).startsWith(surfacePrefix)
                    ? key.substring(surfacePrefix.length()) : key;
            if (names.contains(tool)) {
                count++;
            }
        }
        return new BuiltinMcpView(surface.getServerName(), purpose, offered, count, policies.defaultAllow());
    }
}
