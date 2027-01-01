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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — MCP Server 의 연결 상태는 지금 그 서버를 맡은 워커만 쓴다. 설정 편집으로 교체된 옛 워커의
 * 수신 스트림이 interrupt 로 깨지 못하고 있다가 뒤늦게 끊기거나 수신 채널 미지원으로 떨어져도, 새 워커가 붙어 있는
 * 서버의 상태는 CONNECTED 그대로이고 옛 연결의 오류를 달지 않는다.
 */
class McpReplacedWorkerCannotWriteStatusTest {

    /** 끝나야 할 워커를 못 본 척하지 않기 위한 안전 한도일 뿐, 시간을 재는 값이 아니다. */
    private static final long DEADLINE_MS = 5_000;

    private final AtomicReference<List<RemoteMcpServer>> stored =
            new AtomicReference<>(List.of(server("http://localhost/old")));
    private final List<Thread> workers = new CopyOnWriteArrayList<>();
    /** endpoint → 그 워커의 수신 스트림이 끝나며 던질 예외. 소켓 read 처럼 interrupt 로 풀리지 않는다. */
    private final Map<String, CountDownLatch> streamEnds = new ConcurrentHashMap<>();
    private final Map<String, CountDownLatch> streamOpened = new ConcurrentHashMap<>();
    private final Map<String, RuntimeException> endsWith = new ConcurrentHashMap<>();

    private McpConnectionManager manager;

    @BeforeEach
    void setUp() {
        RemoteMcpServerRepository repository = mock(RemoteMcpServerRepository.class);
        when(repository.findByEnabledTrue()).thenAnswer(inv -> stored.get());

        McpToolRegistry registry = new McpToolRegistry(event -> { });
        McpToolClient client = new BlockingStreamClient();
        McpToolDiscoveryService discovery = new McpToolDiscoveryService(repository, client, registry);

        manager = new McpConnectionManager(repository, client, discovery, registry, 20L, 100L, 50L,
                ms -> { throw new InterruptedException(); }, runnable -> {
                    Thread t = new Thread(runnable);
                    workers.add(t);
                    return t;
                });
    }

    @AfterEach
    void tearDown() {
        manager.stop();
        streamEnds.values().forEach(CountDownLatch::countDown);
    }

    @Test
    void brokenStreamOfTheReplacedWorkerDoesNotMarkTheServerDisconnected() throws InterruptedException {
        endsWith.put("http://localhost/old", new McpToolClient.McpClientException("MCP 수신 스트림 끊김"));

        Thread replaced = replaceWorker();
        endStream("http://localhost/old", replaced);

        assertConnectedWithoutError();
    }

    @Test
    void streamUnsupportedFromTheReplacedWorkerDoesNotMarkTheServerPolling() throws InterruptedException {
        endsWith.put("http://localhost/old", new McpToolClient.McpStreamUnsupportedException("GET 405"));

        Thread replaced = replaceWorker();
        endStream("http://localhost/old", replaced);

        assertConnectedWithoutError();
    }

    /** 옛 워커가 스트림에 앉은 채 설정 편집으로 새 워커가 붙고, 새 워커도 스트림에 앉을 때까지 기다린다. */
    private Thread replaceWorker() throws InterruptedException {
        manager.startOnReady();
        awaitOpened("http://localhost/old");

        stored.set(List.of(server("http://localhost/new")));
        manager.resync();
        awaitOpened("http://localhost/new");
        assertThat(manager.status(1L).state()).isEqualTo(McpConnectionStatus.State.CONNECTED);
        return workers.get(0);
    }

    private void endStream(String endpoint, Thread worker) throws InterruptedException {
        latch(streamEnds, endpoint).countDown();
        worker.join(DEADLINE_MS);
        assertThat(worker.isAlive()).as("옛 워커가 물러나지 않았다").isFalse();
    }

    private void assertConnectedWithoutError() {
        McpConnectionStatus status = manager.status(1L);
        assertThat(status.state()).isEqualTo(McpConnectionStatus.State.CONNECTED);
        assertThat(status.lastError()).isNull();
    }

    private void awaitOpened(String endpoint) throws InterruptedException {
        assertThat(latch(streamOpened, endpoint).await(DEADLINE_MS, TimeUnit.MILLISECONDS))
                .as("워커가 수신 스트림에 앉지 않았다: " + endpoint).isTrue();
    }

    private static RemoteMcpServer server(String endpoint) {
        return RemoteMcpServer.builder()
                .id(1L).alias("qplay").transport(McpTransport.HTTP)
                .endpoint(endpoint).enabled(true).build();
    }

    private static CountDownLatch latch(Map<String, CountDownLatch> latches, String endpoint) {
        return latches.computeIfAbsent(endpoint, e -> new CountDownLatch(1));
    }

    /** 수신 스트림이 신호를 받을 때까지 interrupt 를 무시하고 앉아 있다가 정해 둔 예외로 끝나는 원격. */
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
            latch(streamOpened, server.getEndpoint()).countDown();
            CountDownLatch end = latch(streamEnds, server.getEndpoint());
            while (true) {
                try {
                    end.await();
                    break;
                } catch (InterruptedException e) {
                    // 소켓 read 는 interrupt 로 깨지 않는다
                }
            }
            RuntimeException failure = endsWith.get(server.getEndpoint());
            if (failure != null) {
                throw failure;
            }
        }
    }
}
