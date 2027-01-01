package com.daquv.quvi.service.mcp.server;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 정방향 서버의 서버→클라이언트 SSE 스트림 보관소 — session 당 하나. 지금 나가는 것은 keepalive 주석뿐이라
 * 채널은 default off({@link #isEnabled})이고, 꺼진 배포의 GET 은 405 다.
 *
 * <p>불변식: (1) 사용자별 동시 스트림 수 상한을 두지 않는다. (2) 회수 경로는 셋(session 무활동 순회,
 * session 만료 시 {@link #close}, keepalive 쓰기 실패)이고 쓰기 실패는 주 경로가 아니다. (3) 무활동 판정은
 * {@code McpSessionStore.get} 만 갱신하는 {@code McpSession.lastAccessMs} 에 기댄다 — 새 JSON-RPC 메서드를
 * 그 조회 없이 처리하면 그 메서드만 보내는 client 가 좀비로 오판된다. (4) keepalive 순회와 요청 스레드는 열린
 * 스트림에 쓰거나 닫지 않고 writer 스레드에 맡긴다 — 안 읽는 client 로의 쓰기는 반환하지 않아, 그 자리에서 하면
 * 그 하나가 모든 스트림의 keepalive 와 회수를 멈춘다. 쓰기가 다음 keepalive 까지 안 끝난 스트림은 쓰기 실패로 보고 회수한다.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
public class McpServerStreamStore {

    private final Map<String, Stream> streams = new ConcurrentHashMap<>();
    private final ScheduledExecutorService scheduler;
    private final ExecutorService writers;
    private final boolean enabled;
    private final long timeoutMs;
    private final long keepaliveMs;
    private final long idleMs;

    public McpServerStreamStore(
            @Value("${" + McpServer.PROPERTY_STREAM_ENABLED + ":false}") boolean enabled,
            @Value("${quvi.mcp-server.stream-timeout-ms:1800000}") long timeoutMs,
            @Value("${quvi.mcp-server.stream-keepalive-ms:20000}") long keepaliveMs,
            @Value("${quvi.mcp-server.stream-idle-ms:600000}") long idleMs) {
        this.enabled = enabled;
        this.timeoutMs = timeoutMs;
        this.keepaliveMs = keepaliveMs;
        this.idleMs = idleMs;
        this.writers = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "mcp-forward-stream-writer");
            t.setDaemon(true);
            return t;
        });
        // 수량 상한 없음: 넘칠 때 오래된 것을 닫으면 축출→재연결→축출 되먹임이 돌고, 거절하면 정상적으로
        // 공존하는 장수 session 들이 자리를 못 잡는다. 스트림 수는 아래 회수 경로와 web_quvi 커넥션 풀이 묶는다.
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "mcp-forward-keepalive");
            t.setDaemon(true);
            return t;
        });
        this.scheduler.scheduleAtFixedRate(this::keepAlive, keepaliveMs, keepaliveMs, TimeUnit.MILLISECONDS);
    }

    /** session 의 수신 스트림을 연다. 같은 session 의 기존 스트림은 닫힌다(재개시). */
    public SseEmitter open(McpSession session) {
        String sessionId = session.getSessionId();
        SseEmitter emitter = newEmitter();
        Stream stream = new Stream(session, emitter, new AtomicLong(), new AtomicBoolean());
        Stream previous = streams.put(sessionId, stream);
        if (previous != null) {
            completeLater(previous);
        }
        emitter.onCompletion(() -> streams.remove(sessionId, stream));
        emitter.onTimeout(() -> {
            streams.remove(sessionId, stream);
            completeQuietly(stream);
        });
        emitter.onError(e -> streams.remove(sessionId, stream));
        // 첫 프레임을 즉시 흘려 응답을 커밋한다. 서블릿은 본문 첫 바이트가 나가야 헤더를 내보내므로,
        // 이게 없으면 client 는 다음 keepalive 틱(최대 20초)까지 200 조차 못 받고, 그 사이 프록시의
        // 서블릿 스레드도 함께 묶인다. 컨트롤러가 emitter 를 돌려주기 전의 send 는 버퍼에 담길 뿐이라 여기서는 바로
        // 써도 막히지 않는다.
        writeKeepAlive(sessionId, stream);
        log.debug("MCP forward 수신 스트림 열림 (userId={}, 활성 {}개)", session.getUserId(), streams.size());
        return emitter;
    }

    /** 이 배포가 수신 스트림 채널을 여는가. 꺼진 배포의 GET 은 405 — "이 엔드포인트는 SSE 를 제공하지 않는다" 의 표현이다. */
    public boolean isEnabled() {
        return enabled;
    }

    /** 테스트가 "쓰기·종료가 모두 던지는 emitter" 를 끼워 넣는 seam. 프로덕션 경로는 이 한 줄이 전부다. */
    SseEmitter newEmitter() {
        return new SseEmitter(timeoutMs);
    }

    /** session 이 끝났을 때 스트림도 닫는다 — {@link McpSessionStore} 의 만료 evict 가 부른다. */
    public void close(String sessionId) {
        Stream stream = streams.remove(sessionId);
        if (stream != null) {
            completeLater(stream);
        }
    }

    /** 테스트·운영 관측용 활성 스트림 수. */
    public int activeCount() {
        return streams.size();
    }

    boolean isOpen(String sessionId) {
        return streams.containsKey(sessionId);
    }

    @PreDestroy
    public void shutdown() {
        scheduler.shutdownNow();
        writers.shutdownNow();
        streams.values().forEach(McpServerStreamStore::completeQuietly);
        streams.clear();
    }

    // 던지면 안 된다: scheduleAtFixedRate 는 task 가 한 번 던지면 이후 실행을 조용히 전부 취소해, 끊긴 client
    // 하나로 서버 전체의 keepalive 가 멎고 새 스트림은 첫 쓰기로 헤더를 못 내보낸다.
    void keepAlive() {
        try {
            long now = System.currentTimeMillis();
            streams.forEach((sessionId, stream) -> {
                long writingSince = stream.writingSince().get();
                if (isIdle(stream, now)) {
                    reclaimIdle(sessionId, stream, now);
                } else if (writingSince == 0) {
                    sendKeepAlive(sessionId, stream);
                } else if (now - writingSince >= keepaliveMs) {
                    reclaimStalled(sessionId, stream, now - writingSince);
                }
                // 앞 쓰기가 아직 진행 중이면 이번 틱은 건너뛴다 — 같은 스트림에 쓰기를 쌓지 않는다.
            });
        } catch (Exception e) {
            log.warn("MCP forward keepalive 순회 실패: {}", e.toString());
        }
    }

    /** {@code idleMs <= 0} 이면 유휴 회수를 끄는 것 — emitter timeout 만 남는다. */
    private boolean isIdle(Stream stream, long now) {
        return idleMs > 0 && now - stream.session().getLastAccessMs() > idleMs;
    }

    // 살아 있다고 보는 스트림이라 completeQuietly 로 닫는다. 쓰기 실패로 죽은 것이 확인된 sendKeepAlive 와 반대다.
    private void reclaimIdle(String sessionId, Stream stream, long now) {
        if (streams.remove(sessionId, stream)) {
            log.info("MCP forward 수신 스트림 회수 — session 무활동 {}초 (userId={}, 활성 {}개)",
                    (now - stream.session().getLastAccessMs()) / 1000L,
                    stream.session().getUserId(), streams.size());
            completeLater(stream);
        }
    }

    // 막힌 쓰기는 끊을 수 없다. 맵에서 빼 keepalive 를 멈추고, 닫기는 그 쓰기를 잡고 있는 writer 가 쓰기를 마친 뒤
    // 이어서 한다(writeKeepAlive) — complete 는 emitter 의 쓰기 잠금을 기다리므로 따로 writer 를 걸면 안 읽는 client
    // 하나가 스레드 둘을 묶는다.
    private void reclaimStalled(String sessionId, Stream stream, long stalledMs) {
        if (streams.remove(sessionId, stream)) {
            log.info("MCP forward 수신 스트림 회수 — keepalive 쓰기 {}초째 미완료 (userId={}, 활성 {}개)",
                    stalledMs / 1000L, stream.session().getUserId(), streams.size());
            stream.closeAfterWrite().set(true);
            // 플래그를 세우는 사이 쓰기가 끝났으면 이어서 닫을 writer 가 없다.
            if (stream.writingSince().get() == 0) {
                completeLater(stream);
            }
        }
    }

    private void sendKeepAlive(String sessionId, Stream stream) {
        if (!stream.writingSince().compareAndSet(0, System.currentTimeMillis())) {
            return;
        }
        try {
            writers.execute(() -> writeKeepAlive(sessionId, stream));
        } catch (RejectedExecutionException e) {
            stream.writingSince().set(0); // shutdown 중
        }
    }

    // 실패한 emitter 는 맵에서 빼는 것으로 끝이고 complete() 를 부르지 않는다. 이미 끝난 응답에 부르면 컨테이너가
    // AsyncRequestNotUsableException 을 async 결과로 재-dispatch 해 정상적인 client 이탈마다 ERROR 가 쌓인다.
    // 회수는 로그를 남긴다 — 닫힘이 안 찍히면 활성 수 증가가 누수인지 정상인지 구별할 수 없다.
    private void writeKeepAlive(String sessionId, Stream stream) {
        try {
            stream.emitter().send(SseEmitter.event().comment("keepalive"));
        } catch (Exception e) {
            if (streams.remove(sessionId, stream)) {
                log.info("MCP forward 수신 스트림 회수 — client 이탈 (userId={}, 활성 {}개)",
                        stream.session().getUserId(), streams.size());
            }
        } finally {
            stream.writingSince().set(0);
            if (stream.closeAfterWrite().get()) {
                completeQuietly(stream);
            }
        }
    }

    // complete 도 막힌 쓰기의 잠금을 기다리므로 부른 스레드(순회·요청)에서 하지 않는다.
    private void completeLater(Stream stream) {
        try {
            writers.execute(() -> completeQuietly(stream));
        } catch (RejectedExecutionException ignored) {
            // shutdown 중 — 응답은 컨테이너가 닫는다.
        }
    }

    // 그 사이 client 가 먼저 사라졌을 수 있어 예외는 정리 실패가 아니라 "이미 끝났다" 는 뜻이다.
    // 쓰기 실패로 죽은 것이 확인된 스트림에는 쓰지 말 것(writeKeepAlive 참조).
    private static void completeQuietly(Stream stream) {
        try {
            stream.emitter().complete();
        } catch (Exception ignored) {
            // 이미 끊긴 응답 — 맵에서 뺀 것으로 회수는 끝났다.
        }
    }

    /**
     * {@code writingSince}: 진행 중인 keepalive 쓰기를 맡긴 시각(epoch ms), 없으면 0.
     * {@code closeAfterWrite}: 막힌 쓰기가 끝나면 그 writer 가 이어서 닫는다.
     */
    private record Stream(McpSession session, SseEmitter emitter, AtomicLong writingSince,
                          AtomicBoolean closeAfterWrite) {

        String sessionId() {
            return session.getSessionId();
        }
    }
}
