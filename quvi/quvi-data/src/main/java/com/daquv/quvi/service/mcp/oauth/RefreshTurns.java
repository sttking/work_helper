package com.daquv.quvi.service.mcp.oauth;

import com.daquv.quvi.service.mcp.McpToolClient;
import com.daquv.quvi.service.scheduler.LeaseService;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 한 grant 의 refresh 는 한 번에 하나만 — 사람과 MCP 서버마다 차례를 하나 둔다. 차례를 받은 쪽은 저장된 grant 를 다시 읽고, 그새 새
 * token 이 있으면 보내지 않는다. 한 번만 쓰이는 refresh token 이 두 번 오면 인가 서버는 훔친 것으로 보고 이긴 호출이 받은 token
 * 까지 거두므로, 겹쳐 보낸 뒤에 수습할 길은 없다.
 *
 * <p>한 프로세스 안은 잠금으로, 프로세스 사이는 lease 로 줄 세운다. 기다리는 동안 DB connection 을 쥐지 않는다 — 트랜잭션 안에서
 * 부르지 않는다.
 */
@Slf4j
@Component
public class RefreshTurns {

    /** 프로세스 사이의 배타 — 이 프로세스가 이미 쥔 key 에도 false 다. */
    public interface Lease {

        /** 프로세스가 하나인 배포. */
        Lease ALWAYS = new Lease() {
            @Override
            public boolean tryAcquire(String key, long seconds) {
                return true;
            }

            @Override
            public void release(String key) {
            }
        };

        boolean tryAcquire(String key, long seconds);

        void release(String key);
    }

    /** 받은 차례 — 받은 스레드가 닫는다. */
    interface Turn extends AutoCloseable {
        @Override
        void close();
    }

    private static final class Line {
        final ReentrantLock lock = new ReentrantLock(true);
        // 쥐었거나 기다리는 호출의 수 — 0 이 되면 줄을 치운다. map 의 compute 안에서만 바꾼다.
        int callers;
    }

    private static final long POLL_MS = 100;

    private final Map<String, Line> lines = new ConcurrentHashMap<>();
    private final Lease lease;
    private final long waitMs;
    private final long leaseSeconds;

    /** @param requestTimeoutMs refresh 요청 하나의 상한 */
    public RefreshTurns(Lease lease, long requestTimeoutMs) {
        this.lease = lease;
        // 앞선 호출 하나가 상한까지 걸려도 기다린다.
        this.waitMs = requestTimeoutMs + 10_000;
        // 요청이 끝나기 전에 lease 가 만료되면 다른 프로세스가 같은 refresh token 을 보낸다 — 연결과 저장의 몫까지 넉넉히 둔다.
        this.leaseSeconds = requestTimeoutMs / 1000 + 60;
    }

    @Autowired
    public RefreshTurns(LeaseService leases, @Value("${app.mcp.response-timeout-ms:30000}") long requestTimeoutMs) {
        this(new Lease() {
            @Override
            public boolean tryAcquire(String key, long seconds) {
                return leases.tryAcquire(key, leases.self(), seconds);
            }

            @Override
            public void release(String key) {
                leases.release(key, leases.self());
            }
        }, requestTimeoutMs);
    }

    /**
     * 차례가 올 때까지 기다린다.
     *
     * @throws McpToolClient.McpClientException 앞선 호출이 끝나지 않는다 — 일시 실패이고 grant 는 그대로다
     */
    Turn take(String person, String server) {
        String key = keyOf(person, server);
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMs);
        Line line = lines.compute(key, (k, existing) -> {
            Line l = existing == null ? new Line() : existing;
            l.callers++;
            return l;
        });
        boolean locked = false;
        boolean taken = false;
        try {
            locked = line.lock.tryLock(waitMs, TimeUnit.MILLISECONDS);
            while (locked && !(taken = lease.tryAcquire(key, leaseSeconds)) && System.nanoTime() < deadline) {
                Thread.sleep(POLL_MS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new McpToolClient.McpClientException("MCP 서버의 토큰을 다시 받기를 기다리다 멈춤", e);
        } finally {
            if (!taken) {
                leave(key, line, locked);
            }
        }
        if (!taken) {
            throw new McpToolClient.McpClientException("다른 호출이 MCP 서버의 토큰을 다시 받는 중 — 끝나지 않아 멈춤");
        }
        return () -> {
            try {
                lease.release(key);
            } catch (RuntimeException e) {
                // 받은 token 은 이미 저장됐다 — 놓지 못한 lease 는 만료된다.
                log.warn("[mcp-refresh] lease 를 놓지 못함: {}", e.toString());
            } finally {
                leave(key, line, true);
            }
        };
    }

    private void leave(String key, Line line, boolean locked) {
        if (locked) {
            line.lock.unlock();
        }
        lines.computeIfPresent(key, (k, l) -> --l.callers == 0 ? null : l);
    }

    // lease key 는 128자까지이고 로그에 남는다 — 사람과 주소를 그대로 싣지 않는다.
    private static String keyOf(String person, String server) {
        try {
            return "mcp-refresh:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest((person + "\n" + server).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
