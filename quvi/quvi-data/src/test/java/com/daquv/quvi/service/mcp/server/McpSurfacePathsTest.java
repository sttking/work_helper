package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * Purpose: invariant — 정방향 MCP 의 반쪽(Tool Policy 접두사의 단위)은 BOT·DATA 둘이고, 경로는 {@code /mcp/data} 하나다 — 운영 반쪽(BOT)도
 *          자기 경로를 두지 않는다. 문 하나(ONE)는 경로를 새로 두지 않고 데이터 반쪽의 경로와 서버 이름에 서며 모든 정방향 경로가
 *          그 문이다. 정방향 경로 밖의 경로는 어느 표면도 아니다. Data Endpoint 도구는 데이터 표면의 catalog 에 서고, 보고서 초안을
 *          돌려주는 {@code MakeReport} 는 없다.
 *
 * Rule: MF-I9, MSF-I10
 */
class McpSurfacePathsTest {

    private static MockHttpServletRequest post(String path) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setServletPath(path);
        return request;
    }

    @Test
    void thereAreTwoHalves_andTheDoorStandsAtTheDataPath() {
        assertThat(McpSurface.PATHS).containsExactly(McpSurface.BOT, McpSurface.DATA);
        assertThat(McpSurface.values()).containsExactly(McpSurface.BOT, McpSurface.DATA, McpSurface.ONE);
        assertThat(McpSurface.ONE.getPath()).isEqualTo(McpSurface.DATA.getPath());
        assertThat(McpSurface.ONE.getServerName()).isEqualTo(McpSurface.DATA.getServerName());
        assertThat(McpSurface.DATA.getPath()).isEqualTo("/mcp/data");
        assertThat(McpSurface.BOT.getPath()).isEqualTo(McpSurface.DATA.getPath());
        assertThat(McpServer.surfaceOf(post("/mcp/data"))).contains(McpSurface.ONE);
    }

    @Test
    void onlyTheSurfacePathsAreSurfaces() {
        assertThat(McpSurface.PATHS.stream().map(McpSurface::getPath))
                .allSatisfy(path -> assertThat(McpServer.ENDPOINT_MATCHER.matches(post(path))).as(path).isTrue());
        assertThat(McpServer.surfaceOf(post("/mcp/other"))).isEmpty();
        assertThat(McpServer.ENDPOINT_MATCHER.matches(post("/mcp/other"))).isFalse();
    }

    @Test
    void theDataEndpointToolsStandOnTheDataSurface_andNoToolDraftsAReportForTheCaller() {
        Set<String> catalog = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        catalog.addAll(McpDataPlaneService.catalog());

        assertThat(catalog).containsAll(McpDataEndpointCatalog.names()).contains("ListTables", "ExecuteSql")
                .doesNotContain("MakeReport");
        assertThat(McpDataPlaneService.catalogInOrder()).as("catalogInOrder 는 catalog 와 같은 이름 집합이다")
                .containsExactlyInAnyOrderElementsOf(catalog)
                .doesNotHaveDuplicates();
        assertThat(McpSurface.PATHS.stream().map(McpSurface::getServerName))
                .as("serverName 은 Tool Policy 접두사·OAuth scope 이름이다")
                .containsExactly("quvi", "quvi-data");
    }
}
