package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — Data Endpoint 도구는 데이터를 묻는 도구({@code AskData})를 갖지 않는다. 데이터는 데이터 표면에서 받아 그 답의
 * {@code workflowId}·{@code index} 를 {@code CreateDataEndpoint} 에 넘긴다. tools/list 가 내는 이름은 Gateway 가 정책을 거는 후보
 * 목록({@link McpDataEndpointCatalog#names()})과 같은 집합이다. 읽기만 하는 {@code ReadDataEndpoint} 는 자기 Tool Policy 줄이 없고
 * {@code CallDataEndpoint} 의 것을 따른다 — endpoint 를 도구로 세운 이름과 같다.
 *
 * Rule: MSF-IR5, MSF-IR12
 */
class McpDataEndpointCatalogTest {

    @Test
    void theSurfaceHasNoAskData_andItsListMatchesTheGatewayCandidates() {
        List<String> listed = new ArrayList<>();
        for (JsonNode tool : McpDataEndpointCatalog.listTools().path("tools")) {
            listed.add(tool.path("name").asText());
        }

        assertThat(listed).doesNotContain("AskData");
        assertThat(McpDataEndpointCatalog.names()).doesNotContain("AskData");
        assertThat(listed).containsExactlyInAnyOrderElementsOf(McpDataEndpointCatalog.names());
    }

    @Test
    void theReadToolIsAReadAndAnswersToTheCallToolsPolicy_likeAnEndpointKeptAsATool() {
        assertThat(McpDataEndpointCatalog.names()).contains("ReadDataEndpoint");
        assertThat(McpDataEndpointCatalog.isRead("ReadDataEndpoint")).isTrue();

        assertThat(McpDataEndpointCatalog.policyToolOf("ReadDataEndpoint")).isEqualTo("CallDataEndpoint");
        assertThat(McpDataEndpointCatalog.policyToolOf("ep_branch-sales")).isEqualTo("CallDataEndpoint");
        assertThat(McpDataEndpointCatalog.names().stream()
                .filter(name -> !McpDataEndpointCatalog.policyToolOf(name).equals(name)))
                .as("a tool with no policy row of its own").containsExactly("ReadDataEndpoint");
    }

}
