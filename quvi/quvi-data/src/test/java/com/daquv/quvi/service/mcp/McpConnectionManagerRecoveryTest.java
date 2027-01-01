package com.daquv.quvi.service.mcp;

import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.repository.RemoteMcpServerRepository;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntPredicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-08-11 quvi 기동 시각에 원격 MCP Server(q-play)가 응답하지 않아 도구 발견이
 * 실패했고, 재시도 경로가 없어 <b>도구 0개 상태가 16시간 지속</b>됐다. 그동안 봇은 정상으로 보였고
 * 운영자가 수동으로 refresh 를 누르고 나서야 복구됐다.
 *
 * <p>잠그는 것: 기동 시점의 발견 실패는 영구 상태가 아니다 — 원격이 살아나면 <b>수동 개입 없이</b>
 * 레지스트리가 채워진다. 재시도 간격은 두 배씩 늘다 max-delay 에서 멈추고(복구가 그 간격 안에 보인다),
 * 성공 뒤의 실패는 처음 간격부터 다시 센다.
 *
 * <p>대기는 실제로 자지 않는다 — 워커가 청한 간격과 그 순간의 상태를 기록하고, 시나리오가 원격을 켜고 끈다.
 *
 * Rule: MC-I5
 */
class McpConnectionManagerRecoveryTest {

    private static final long INITIAL_MS = 20;
    private static final long MAX_MS = 100;
    private static final long POLL_MS = 50;
    /** 시나리오가 끝내지 못한 워커를 못 본 척하지 않기 위한 안전 한도일 뿐, 시간을 재는 값이 아니다. */
    private static final long JOIN_MS = 30_000;

    private final RemoteMcpServer qplay = RemoteMcpServer.builder()
            .id(1L).alias("qplay").transport(McpTransport.HTTP)
            .endpoint("http://localhost/mcp").enabled(true).build();

    /** 원격이 떠 있는지 — 시나리오가 도중에 뒤집는다. */
    private final AtomicBoolean remoteUp = new AtomicBoolean(false);
    private final AtomicReference<Thread> worker = new AtomicReference<>();

    /** 워커의 n번째 대기(0부터)에서 할 일. false 면 워커를 멈춘다. */
    private volatile IntPredicate scenario = step -> false;
    private final List<Wait> waits = new CopyOnWriteArrayList<>();

    private record Wait(long delayMs, McpConnectionStatus status, boolean registryEmpty) {}

    private McpToolRegistry registry;
    private McpConnectionManager manager;

    @BeforeEach
    void setUp() {
        RemoteMcpServerRepository repository = mock(RemoteMcpServerRepository.class);
        when(repository.findByEnabledTrue()).thenReturn(List.of(qplay));

        registry = new McpToolRegistry(event -> { });
        McpToolClient client = new ScriptedClient();
        McpToolDiscoveryService discovery = new McpToolDiscoveryService(repository, client, registry);

        manager = new McpConnectionManager(repository, client, discovery, registry,
                INITIAL_MS, MAX_MS, POLL_MS, this::recordWait, runnable -> {
                    Thread t = new Thread(runnable);
                    worker.set(t);
                    return t;
                });
    }

    @AfterEach
    void tearDown() {
        manager.stop();
    }

    @Test
    void registry_recovers_without_manual_refresh_after_remote_comes_back() throws InterruptedException {
        scenario = step -> {
            if (step == 4) remoteUp.set(true);   // 다섯 번 실패한 뒤 원격이 살아난다. 운영자는 아무것도 누르지 않는다.
            if (step == 5) remoteUp.set(false);  // 발견 뒤 다시 끊긴다.
            return step < 6;
        };

        runWorkerToEnd();

        // 사고 재현: 기동 시점에 원격이 죽어 있다 — 발견 실패, 레지스트리 0개, 그래도 재시도는 이어진다.
        assertThat(waits.subList(0, 5)).allSatisfy(w -> {
            assertThat(w.registryEmpty()).isTrue();
            assertThat(w.status().state()).isEqualTo(McpConnectionStatus.State.DISCONNECTED);
        });
        // 원격 복구 → 발견 → 수신 채널이 없으니 폴링 대기.
        Wait afterRecovery = waits.get(5);
        assertThat(afterRecovery.registryEmpty()).isFalse();
        assertThat(afterRecovery.status().state()).isEqualTo(McpConnectionStatus.State.POLLING);
        assertThat(afterRecovery.status().lastDiscoveryAtMs()).isNotNull();
        assertThat(registry.all()).containsKey("qplay__github_read_file");

        assertThat(waits).extracting(Wait::delayMs)
                .containsExactly(20L, 40L, 80L, 100L, 100L, POLL_MS, INITIAL_MS);
    }

    @Test
    void failure_state_carries_the_reason_so_the_screen_can_show_it() throws InterruptedException {
        runWorkerToEnd();

        assertThat(waits).hasSize(1);
        assertThat(manager.status(1L).lastError()).contains("connection refused");
    }

    private void recordWait(long ms) throws InterruptedException {
        int step = waits.size();
        waits.add(new Wait(ms, manager.status(1L), registry.all().isEmpty()));
        if (!scenario.test(step)) {
            throw new InterruptedException();
        }
    }

    private void runWorkerToEnd() throws InterruptedException {
        manager.startOnReady();
        Thread t = worker.get();
        assertThat(t).as("워커가 시작되지 않았다").isNotNull();
        t.join(JOIN_MS);
        assertThat(t.isAlive()).as("시나리오가 끝났는데 워커가 멈추지 않았다").isFalse();
    }

    /** {@link #remoteUp} 이 false 인 동안 모든 호출이 연결 실패로 떨어지는 원격 서버. */
    private final class ScriptedClient implements McpToolClient {

        @Override
        public List<McpToolSpec> listTools(RemoteMcpServer server) {
            requireUp();
            return List.of(new McpToolSpec("github_read_file", "read a file", Map.of("type", "object")));
        }

        /** 이 테스트는 저장 전 시험을 안 본다 — 살아 있는 원격이면 listTools 와 같은 답이면 된다. */
        @Override
        public List<McpToolSpec> probeTools(RemoteMcpServer draft) {
            return listTools(draft);
        }

        @Override
        public String callTool(RemoteMcpServer server, String toolName, Map<String, Object> arguments, String userId) {
            requireUp();
            return "";
        }

        @Override
        public void reconnect(RemoteMcpServer server) {
            requireUp();
        }

        @Override
        public void release(Long serverId) {
        }

        @Override
        public void consumeNotifications(RemoteMcpServer server, McpNotificationListener listener) {
            requireUp();
            // 수신 채널 미지원 원격 — 관리자는 폴링으로 내려가야 하고, 그 폴링이 재발견을 계속 돌린다.
            throw new McpStreamUnsupportedException("no receive channel");
        }

        private void requireUp() {
            if (!remoteUp.get()) {
                throw new McpClientException("connection refused");
            }
        }
    }
}
