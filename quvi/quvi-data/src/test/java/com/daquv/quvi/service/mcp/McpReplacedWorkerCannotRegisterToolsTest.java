package com.daquv.quvi.service.mcp;

import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.repository.RemoteMcpServerRepository;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 꺼지거나 지워진 MCP Server 의 tool 은 registry 에 다시 들어가지 않고, 편집된 서버의 tool 은
 * 옛 설정으로 덮이지 않는다. interrupt 로 깨지 못한 옛 연결 워커가 그 뒤에 {@code tools/list_changed} 를 받아도
 * 마찬가지다 — 그 워커가 쥔 서버는 시작할 때의 사본이라 enabled 와 옛 alias 를 그대로 들고 있다.
 *
 * Rule: MC-C2
 */
class McpReplacedWorkerCannotRegisterToolsTest {

    private static final long DEADLINE_MS = 5_000;

    private final RemoteMcpServer qplay = server("qplay");

    private final AtomicReference<List<RemoteMcpServer>> stored = new AtomicReference<>(List.of(qplay));
    /** alias → 그 워커의 수신 스트림이 {@code list_changed} 를 내보낼 신호. 소켓 read 처럼 interrupt 로 풀리지 않는다. */
    private final Map<String, CountDownLatch> notify = new ConcurrentHashMap<>();
    /** alias → 그 워커의 listener 가 돌아왔다는 신호. */
    private final Map<String, CountDownLatch> delivered = new ConcurrentHashMap<>();

    private McpToolRegistry registry;
    private McpConnectionManager manager;

    @BeforeEach
    void setUp() {
        RemoteMcpServerRepository repository = mock(RemoteMcpServerRepository.class);
        when(repository.findByEnabledTrue()).thenAnswer(inv -> stored.get());

        registry = new McpToolRegistry(event -> { });
        McpToolClient client = new BlockingStreamClient();
        McpToolDiscoveryService discovery = new McpToolDiscoveryService(repository, client, registry);

        manager = new McpConnectionManager(repository, client, discovery, registry, 20L, 100L, 50L);
    }

    @AfterEach
    void tearDown() {
        manager.stop();
        notify.values().forEach(CountDownLatch::countDown);
    }

    @Test
    void disabledServerIsNotRegisteredAgainByTheStoppedWorker() throws InterruptedException {
        manager.startOnReady();
        awaitTrue(() -> registry.all().containsKey("qplay__read"), "처음 발견이 registry 에 오지 않았다");

        stored.set(List.of()); // 꺼짐 또는 삭제
        manager.resync();
        assertThat(registry.all()).isEmpty();

        deliverListChanged("qplay");

        assertThat(registry.all()).isEmpty();
    }

    @Test
    void editedServerToolsAreNotOverwrittenByTheReplacedWorker() throws InterruptedException {
        manager.startOnReady();
        awaitTrue(() -> registry.all().containsKey("qplay__read"), "처음 발견이 registry 에 오지 않았다");

        stored.set(List.of(server("crm"))); // 같은 서버의 alias 편집이 승인됐다
        manager.resync();
        awaitTrue(() -> registry.all().containsKey("crm__read"), "새 워커의 발견이 registry 에 오지 않았다");

        deliverListChanged("qplay");

        assertThat(registry.all()).containsOnlyKeys("crm__read");
    }

    private void deliverListChanged(String alias) throws InterruptedException {
        latch(notify, alias).countDown();
        assertThat(latch(delivered, alias).await(DEADLINE_MS, TimeUnit.MILLISECONDS))
                .as("옛 워커의 listener 가 돌지 않았다").isTrue();
    }

    private static RemoteMcpServer server(String alias) {
        return RemoteMcpServer.builder()
                .id(1L).alias(alias).transport(McpTransport.HTTP)
                .endpoint("http://localhost/" + alias).enabled(true).build();
    }

    private static CountDownLatch latch(Map<String, CountDownLatch> latches, String alias) {
        return latches.computeIfAbsent(alias, a -> new CountDownLatch(1));
    }

    private static void awaitTrue(Supplier<Boolean> condition, String message) {
        long deadline = System.currentTimeMillis() + DEADLINE_MS;
        while (System.currentTimeMillis() < deadline) {
            if (condition.get()) {
                return;
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(message, e);
            }
        }
        throw new AssertionError(message);
    }

    /** 수신 스트림이 신호를 받을 때까지 interrupt 를 무시하고 앉아 있다가 {@code list_changed} 하나를 내보내는 원격. */
    private final class BlockingStreamClient implements McpToolClient {

        @Override
        public List<McpToolSpec> listTools(RemoteMcpServer server) {
            return List.of(new McpToolSpec("read", "read", Map.of("type", "object")));
        }

        @Override
        public List<McpToolSpec> probeTools(RemoteMcpServer draft) {
            return listTools(draft);
        }

        @Override
        public String callTool(RemoteMcpServer server, String toolName, Map<String, Object> arguments, String userId) {
            return "";
        }

        @Override
        public void reconnect(RemoteMcpServer server) {
        }

        @Override
        public void release(Long serverId) {
        }

        @Override
        public void consumeNotifications(RemoteMcpServer server, McpNotificationListener listener) {
            boolean interrupted = false;
            CountDownLatch gate = latch(notify, server.getAlias());
            while (true) {
                try {
                    gate.await();
                    break;
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            listener.onToolListChanged(server);
            latch(delivered, server.getAlias()).countDown();
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
