package com.daquv.quvi.service.mcp;

import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.service.event.RemoteMcpServerEvents;
import com.daquv.quvi.repository.RemoteMcpServerRepository;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadFactory;

/**
 * enabled MCP Server마다 연결을 하나씩 붙들고 살린다 — 발견의 <b>시점</b>을 소유하는 곳.
 *
 * <p>서버당 데몬 스레드 1개가 돈다: {@code initialize} → {@code tools/list} → 수신 스트림 blocking 소비
 * → 끊기면 backoff 후 처음부터. 발견이 이 루프의 부산물이라는 게 요점이다 — 실패한 발견은 다음 바퀴에
 * 다시 시도될 뿐, "실패한 채로 남는" 상태가 되지 않는다. 발견을 기동 이벤트 같은 일회성 액션으로 떼어내면
 * 그 순간 원격 서버가 안 떠 있을 때 도구 0개 상태가 재시도 없이 남는다.
 *
 * <p><b>함정</b>: 워커 스레드는 소켓 read 에 blocking 으로 앉아 있어 interrupt 로 즉시 깨지 못한다.
 * 그래서 데몬 스레드다 — JVM 종료를 막지 않는다. {@link #stop()} 은 최선의 통보이지 join 이 아니다.
 */
@Slf4j
@Service
public class McpConnectionManager {

    /** 워커의 대기. interrupt 되면 {@link InterruptedException} 으로 깨어나야 한다 — 대기 중인 워커를 멈추는 길이 그것뿐이다. */
    @FunctionalInterface
    interface Sleeper {
        void sleep(long ms) throws InterruptedException;
    }

    private final RemoteMcpServerRepository remoteMcpServerRepository;
    private final McpToolClient mcpToolClient;
    private final McpToolDiscoveryService discoveryService;
    private final McpToolRegistry registry;
    private final long initialDelayMs;
    private final long maxDelayMs;
    /** 수신 채널을 제공하지 않는 서버의 재발견 주기. */
    private final long pollIntervalMs;
    private final Sleeper sleeper;
    private final ThreadFactory threadFactory;

    private final Map<Long, Thread> workers = new ConcurrentHashMap<>();
    /** serverId → 워커가 붙들고 있는 설정 지문. 바뀌면 워커를 갈아끼운다. */
    private final Map<Long, String> fingerprints = new ConcurrentHashMap<>();
    private final Map<Long, McpConnectionStatus> statuses = new ConcurrentHashMap<>();

    private volatile boolean running = true;

    @Autowired
    public McpConnectionManager(RemoteMcpServerRepository remoteMcpServerRepository, McpToolClient mcpToolClient,
                                McpToolDiscoveryService discoveryService, McpToolRegistry registry,
                                @Value("${app.mcp.reconnect.initial-delay-ms:2000}") long initialDelayMs,
                                @Value("${app.mcp.reconnect.max-delay-ms:300000}") long maxDelayMs,
                                @Value("${app.mcp.poll-interval-ms:300000}") long pollIntervalMs) {
        this(remoteMcpServerRepository, mcpToolClient, discoveryService, registry,
                initialDelayMs, maxDelayMs, pollIntervalMs, Thread::sleep, Thread::new);
    }

    /** 테스트가 대기와 워커 생성을 갈아끼운다 — 실제 시간을 재지 않고 backoff 를 한 걸음씩 본다. */
    McpConnectionManager(RemoteMcpServerRepository remoteMcpServerRepository, McpToolClient mcpToolClient,
                         McpToolDiscoveryService discoveryService, McpToolRegistry registry,
                         long initialDelayMs, long maxDelayMs, long pollIntervalMs,
                         Sleeper sleeper, ThreadFactory threadFactory) {
        this.remoteMcpServerRepository = remoteMcpServerRepository;
        this.mcpToolClient = mcpToolClient;
        this.discoveryService = discoveryService;
        this.registry = registry;
        this.initialDelayMs = initialDelayMs;
        this.maxDelayMs = maxDelayMs;
        this.pollIntervalMs = pollIntervalMs;
        this.sleeper = sleeper;
        this.threadFactory = threadFactory;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void startOnReady() {
        resync();
    }

    /** 커밋된 설정만 붙는다 — 롤백된 편집으로 연결을 갈아끼우지 않으려고 AFTER_COMMIT 이다. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onConnectionConfigChanged(RemoteMcpServerEvents.ConnectionConfigChanged event) {
        log.info("MCP 연결 설정 변경 감지 — 워커 재동기화 (reason={})", event.reason());
        resync();
    }

    /**
     * 다른 instance 에서 바뀐 등록을 따라간다 — 위의 사건은 바꾼 instance 에만 온다. 같으면 아무것도 하지 않는다: {@link #resync()} 는
     * 워커 없는 서버의 도구를 떨구므로 바뀐 것 없이 되풀이해 부르면 사람이 방금 새로고침한 것을 지운다.
     */
    @Scheduled(fixedDelayString = "${app.mcp.registration-check-ms:60000}",
            initialDelayString = "${app.mcp.registration-check-ms:60000}")
    public void followRegistrations() {
        Map<Long, String> now = new HashMap<>();
        for (RemoteMcpServer server : McpToolDiscoveryService.connectable(remoteMcpServerRepository.findByEnabledTrue())) {
            if (server.getId() != null) {
                now.put(server.getId(), fingerprint(server));
            }
        }
        if (running && !now.equals(fingerprints)) {
            log.info("MCP 등록이 다른 instance 에서 바뀌었다 — 워커 재동기화");
            resync();
        }
    }

    @PreDestroy
    public void stop() {
        running = false;
        workers.values().forEach(Thread::interrupt);
        workers.clear();
        fingerprints.clear();
    }

    /**
     * 서버 목록/설정 변경을 워커 집합에 반영한다. 서버를 만들거나 고치거나 지운 직후에 부른다 —
     * 안 부르면 다음 재기동까지 옛 설정으로 붙어 있는다.
     */
    public synchronized void resync() {
        if (!running) return;
        List<RemoteMcpServer> enabled = McpToolDiscoveryService.connectable(remoteMcpServerRepository.findByEnabledTrue());
        Set<Long> alive = new HashSet<>();

        for (RemoteMcpServer server : enabled) {
            if (server.getId() == null) continue;
            alive.add(server.getId());
            String fp = fingerprint(server);
            if (fp.equals(fingerprints.get(server.getId())) && workers.containsKey(server.getId())) {
                continue; // 설정 그대로 + 워커 생존 → 연결을 흔들지 않는다
            }
            stopWorker(server.getId());
            startWorker(server, fp);
        }

        for (Long gone : new ArrayList<>(workers.keySet())) {
            if (!alive.contains(gone)) {
                stopWorker(gone);
                statuses.remove(gone);
            }
        }
        // 워커가 없던 서버(승인 전 등록에 수동 refresh 가 넣은 것 등)의 도구도 함께 떨군다.
        registry.retainServers(alive);
    }

    /** 서버별 연결 상태 — {@code /mcp} 화면용. */
    public McpConnectionStatus status(Long serverId) {
        return statuses.get(serverId);
    }

    // ===== 내부 =====

    private void startWorker(RemoteMcpServer server, String fingerprint) {
        Long id = server.getId();
        statuses.put(id, McpConnectionStatus.connecting(id, server.getAlias()));
        Thread t = threadFactory.newThread(() -> runLoop(server));
        t.setName("mcp-conn-" + server.getAlias());
        t.setDaemon(true);
        workers.put(id, t);
        fingerprints.put(id, fingerprint);
        t.start();
    }

    private void stopWorker(Long serverId) {
        Thread t = workers.remove(serverId);
        fingerprints.remove(serverId);
        if (t != null) {
            t.interrupt();
        }
        // 설정이 바뀌었거나 서버가 빠졌다 — 새 워커의 reconnect 는 discovery session 만 다시 열므로 사람 몫은 여기서 버린다.
        mcpToolClient.release(serverId);
    }

    /**
     * 한 서버의 연결 수명주기. 이 루프를 벗어나는 경로는 종료(interrupt/shutdown)뿐이다 — 실패는 전부
     * backoff 후 재진입한다.
     */
    private void runLoop(RemoteMcpServer server) {
        long delayMs = initialDelayMs;
        while (running && !Thread.currentThread().isInterrupted() && isMine(server)) {
            try {
                mcpToolClient.reconnect(server);
                OptionalInt tools = discoveryService.refresh(server, () -> isMine(server));
                if (tools.isEmpty()) return;
                delayMs = initialDelayMs; // 성공 → backoff 리셋

                markDiscovered(server, McpConnectionStatus.State.CONNECTED, tools.getAsInt());
                mcpToolClient.consumeNotifications(server, this::onToolListChanged);

                // 스트림이 정상 종료됐다 — 곧바로 다시 붙되, 서버가 즉시 닫는 경우의 스핀은 막는다.
                if (!sleep(initialDelayMs)) return;

            } catch (McpToolClient.McpStreamUnsupportedException e) {
                if (!isMine(server)) return;
                // 실패가 아니다: 발견은 이미 끝났고 수신 채널만 없다. 주기 폴링으로 최신화한다.
                McpConnectionStatus before = statuses.get(server.getId());
                markDiscovered(server, McpConnectionStatus.State.POLLING, registry.countFor(server.getId()));
                if (before == null || before.state() != McpConnectionStatus.State.POLLING) {
                    log.info("MCP 수신 채널 미지원 — 폴링으로 전환 (alias={}, 주기={}ms)",
                            server.getAlias(), pollIntervalMs);
                }
                if (!sleep(pollIntervalMs)) return;

            } catch (Exception e) {
                // 교체된 워커의 옛 스트림이 뒤늦게 끊긴 것 — 새 워커가 붙어 있는 서버를 끊김으로 덮지 않는다.
                if (!isMine(server)) return;
                statuses.computeIfPresent(server.getId(), (k, s) -> isMine(server) ? s.failed(e.getMessage()) : s);
                log.warn("MCP 연결 실패 (alias={}, {}ms 후 재시도): {}",
                        server.getAlias(), delayMs, e.getMessage());
                if (!sleep(delayMs)) return;
                delayMs = Math.min(delayMs * 2, maxDelayMs);
            }
        }
    }

    /** 스트림 소비 스레드에서 불린다 — 여기서 던지면 살아있는 스트림이 끊기므로 삼킨다. */
    private void onToolListChanged(RemoteMcpServer server) {
        try {
            // 교체·중지된 워커도 깨지 못한 스트림에서 여기로 온다 — server 는 그 워커가 시작할 때의 사본이다.
            OptionalInt tools = discoveryService.refresh(server, () -> isMine(server));
            tools.ifPresent(n -> markDiscovered(server, McpConnectionStatus.State.CONNECTED, n));
        } catch (Exception e) {
            log.warn("MCP list_changed 재발견 실패 (alias={}): {}", server.getAlias(), e.getMessage());
        }
    }

    private void markDiscovered(RemoteMcpServer server, McpConnectionStatus.State state, int tools) {
        long now = System.currentTimeMillis();
        // isMine 은 lambda 안에서 묻는다 — resync 는 워커를 맵에서 뺀 뒤 새 상태를 넣으므로, 밖에서 물으면 그 사이에
        // 옛 워커의 쓰기가 새 워커의 상태를 덮을 수 있다. 실패 쓰기도 같은 이유로 lambda 안에서 묻는다.
        statuses.compute(server.getId(), (k, s) -> !isMine(server) ? s : (s == null
                ? McpConnectionStatus.connecting(server.getId(), server.getAlias())
                : s).discovered(state, tools, now));
    }

    /**
     * 워커가 교체됐으면 옛 스레드는 조용히 물러난다 — interrupt 가 소켓 read 를 못 깨우는 경우 대비.
     * 함정: {@link #resync()} 가 워커를 맵에서 뺀 <b>뒤</b> {@code retainServers} 를 부르는 순서에 기댄다 — 발견
     * 결과 반영은 레지스트리 lock 안에서 이걸 묻기 때문에, 옛 워커가 반영하면 그 뒤의 retainServers 가 떨군다.
     */
    private boolean isMine(RemoteMcpServer server) {
        return Thread.currentThread() == workers.get(server.getId());
    }

    private boolean sleep(long ms) {
        try {
            sleeper.sleep(ms);
            return running;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static String fingerprint(RemoteMcpServer s) {
        return String.join("|",
                String.valueOf(s.getAlias()),
                String.valueOf(s.getTransport()),
                String.valueOf(s.getEndpoint()),
                String.valueOf(s.getAuthMode()),
                String.valueOf(s.getOauthClientId()),
                String.valueOf(s.getOauthIssuer()),
                String.valueOf(s.getOauthScopes()));
    }
}
