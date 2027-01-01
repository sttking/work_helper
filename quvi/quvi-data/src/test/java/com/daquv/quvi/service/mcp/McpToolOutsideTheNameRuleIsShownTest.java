package com.daquv.quvi.service.mcp;

import com.daquv.quvi.dto.connectivity.ConnectivityTestResult;
import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.service.mcp.McpToolRegistry.SkipReason;
import com.daquv.quvi.service.mcp.McpToolRegistry.Skipped;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 이름이 LLM 의 tool 이름 규칙을 어기는 원격 도구는 이름을 바꿔 싣지 않고 빼며, 뺀 도구와 그 사유가
 * 운영자에게 남는다: 발견은 서버별로 기억하고(다음 발견에서 풀리면 지운다), 연결 시험은 저장 전에 경고로 알린다. 사유는 Alias 를
 * 줄이면 풀리는지를 가른다.
 *
 * Rule: MC-I14
 */
class McpToolOutsideTheNameRuleIsShownTest {

    private static final String LONG_NAME = "fetch_repository_contents_with_full_history";

    private final RemoteMcpServer server = server(1L, "github_enterprise_internal");
    private final McpToolClient client = mock(McpToolClient.class);
    private final McpToolRegistry registry = new McpToolRegistry(event -> { });
    private final RemoteMcpServerRepository repository = mock(RemoteMcpServerRepository.class);
    private final McpToolDiscoveryService discovery = new McpToolDiscoveryService(repository, client, registry);

    @BeforeEach
    void setUp() {
        when(repository.existsByIdAndEnabledTrue(any())).thenReturn(true);
    }

    @Test
    void aToolOutsideTheRuleIsLeftOutAndRememberedWithItsReason() {
        when(client.listTools(server)).thenReturn(List.of(spec("search"), spec("github.search"), spec(LONG_NAME)));

        discovery.refresh(server);

        assertThat(registry.all()).containsOnlyKeys("github_enterprise_internal__search");
        int fits = 64 - 2 - LONG_NAME.length();
        assertThat(registry.discovered(1L)).isEqualTo(new McpToolRegistry.Discovered(1, List.of(
                new Skipped("github.search", SkipReason.NAME_CHARACTERS, 0),
                new Skipped(LONG_NAME, SkipReason.TOO_LONG, fits))));
        assertThat(fits).isLessThan(server.getAlias().length()).isPositive();
    }

    @Test
    void theNextDiscoveryWithinTheRuleClearsTheWarning() {
        when(client.listTools(server)).thenReturn(List.of(spec("github.search")));
        discovery.refresh(server);
        when(client.listTools(server)).thenReturn(List.of(spec("search")));

        discovery.refresh(server);

        assertThat(registry.skippedFor(1L)).isEmpty();
    }

    @Test
    void anAliasOutsideTheRuleIsNamedAsTheReason() {
        RemoteMcpServer legacy = server(2L, "doc search");
        when(client.listTools(legacy)).thenReturn(List.of(spec("search")));

        discovery.refresh(legacy);

        assertThat(registry.all()).isEmpty();
        assertThat(registry.skippedFor(2L)).extracting(Skipped::reason).containsExactly(SkipReason.ALIAS_CHARACTERS);
    }

    @Test
    void underAnAliasOutsideTheRuleARemoteNameOutsideItIsNotBlamedOnTheAlias() {
        RemoteMcpServer legacy = server(2L, "doc search");
        String tooLongAlone = "x".repeat(62);
        when(client.listTools(legacy)).thenReturn(List.of(spec("search"), spec("doc.search"), spec(tooLongAlone)));

        discovery.refresh(legacy);

        assertThat(registry.skippedFor(2L)).containsExactly(
                new Skipped("search", SkipReason.ALIAS_CHARACTERS, 0),
                new Skipped("doc.search", SkipReason.NAME_CHARACTERS, 0),
                new Skipped(tooLongAlone, SkipReason.TOO_LONG, 0));
    }

    @Test
    void theConnectionTestWarnsBeforeSaving() {
        when(client.probeTools(server)).thenReturn(List.of(spec("search"), spec(LONG_NAME)));

        ConnectivityTestResult result = new McpConnectivityTester(client).test(server);

        assertThat(result.ok()).isTrue();
        assertThat(result.warning()).contains(LONG_NAME).contains((64 - 2 - LONG_NAME.length()) + "자");
    }

    @Test
    void theConnectionTestWarnsOfEveryToolItWouldLeaveOut() {
        List<McpToolSpec> tooLong = IntStream.range(0, 12)
                .mapToObj(i -> spec(LONG_NAME + "_" + i)).toList();
        when(client.probeTools(server)).thenReturn(tooLong);

        String warning = new McpConnectivityTester(client).test(server).warning();

        assertThat(warning).startsWith("12개").doesNotEndWith("…");
        tooLong.forEach(spec -> assertThat(warning).contains(spec.name() + "("));
    }

    @Test
    void aConnectionTestWithinTheRuleCarriesNoWarning() {
        when(client.probeTools(server)).thenReturn(List.of(spec("search")));

        assertThat(new McpConnectivityTester(client).test(server).warning()).isNull();
    }

    private static RemoteMcpServer server(long id, String alias) {
        return RemoteMcpServer.builder().id(id).alias(alias).transport(McpTransport.HTTP)
                .endpoint("http://localhost/" + id).enabled(true).build();
    }

    private static McpToolSpec spec(String name) {
        return new McpToolSpec(name, name + " tool", Map.of("type", "object"));
    }
}
