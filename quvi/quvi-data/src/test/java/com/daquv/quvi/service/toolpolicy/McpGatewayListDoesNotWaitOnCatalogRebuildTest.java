package com.daquv.quvi.service.toolpolicy;

import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.McpUserGrantRepository;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.agent.MainWiring;
import com.daquv.quvi.service.mcp.McpToolRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-12-10 MCP Gateway 의 Tool Policy 목록이 DB cache 가 식은 요청에 25초 넘게 걸려, 그동안 거르기도
 * 정책 달기도 못 했다. 한 번 지은 뒤의 목록 읽기는 quvi 자체 tool 이름을 다시 읽는 동안 기다리지 않고 지어 둔 이름으로 곧바로
 * 오고, 다시 읽은 이름은 그 뒤의 읽기에 실린다.
 */
@Isolated
class McpGatewayListDoesNotWaitOnCatalogRebuildTest {

    @Test
    void aStaleListAnswersAtOnceAndTheRebuiltNamesReachALaterRead() throws Exception {
        CountDownLatch slowDb = new CountDownLatch(1);
        AtomicInteger reads = new AtomicInteger();
        ToolMainRepository tools = mock(ToolMainRepository.class);
        when(tools.findToolNamesByVersionIdInAndStatus(anyList(), any())).thenAnswer(inv -> {
            if (reads.incrementAndGet() == 1) {
                return List.of("BeforeTool");
            }
            slowDb.await();
            return List.of("AfterTool");
        });
        LayerVersionRepository versions = mock(LayerVersionRepository.class);
        when(versions.findVersionIdsByStatusIn(anyList())).thenReturn(List.of(10L));
        ToolPolicyService policies = mock(ToolPolicyService.class);
        when(policies.read()).thenReturn(new ToolPolicyService.Document(true, Map.of()));
        MainWiring wiring = mock(MainWiring.class);
        when(wiring.carriedOnAnyMain()).thenReturn(name -> true);
        McpGatewayService gateway = new McpGatewayService(policies, tools, versions,
                new McpToolRegistry(event -> { }), mock(RemoteMcpServerRepository.class),
                mock(McpUserGrantRepository.class), wiring);
        AtomicLong now = new AtomicLong(1_000_000L);
        gateway.clock = now::get;
        try {
            assertThat(names(gateway.toolPolicies())).contains("BeforeTool");

            now.addAndGet(McpGatewayService.CATALOG_FRESH_MILLIS + 1);
            McpGatewayService.ToolPolicies stale =
                    CompletableFuture.supplyAsync(gateway::toolPolicies).get(10, TimeUnit.SECONDS);
            assertThat(names(stale)).contains("BeforeTool").doesNotContain("AfterTool");

            slowDb.countDown();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!names(gateway.toolPolicies()).contains("AfterTool") && System.nanoTime() < deadline) {
                Thread.sleep(20);
            }
            assertThat(names(gateway.toolPolicies())).contains("AfterTool").doesNotContain("BeforeTool");
        } finally {
            slowDb.countDown();
            gateway.shutdown();
        }
    }

    private static List<String> names(McpGatewayService.ToolPolicies list) {
        return list.tools().stream().map(McpGatewayService.ToolRow::name).toList();
    }
}
