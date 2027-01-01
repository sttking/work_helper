package com.daquv.quvi.service.mcp.server;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * MCP 정방향 session store — {@code Mcp-Session-Id} → {@link McpSession}.
 *
 * <p>session 의 상태는 이 instance 의 메모리에만 있다. 다른 instance 가 연 session 은 그 이름({@link McpSessionTicket})으로
 * {@link #adopt 이어받는다} — 이어지는 것은 연결이고, 그 instance 가 보관한 결과(Query Scope)와 결과 번호는 이어지지 않는다. TTL 만료는 두 길로 회수한다 — {@link #get} 시 그
 * session 만 검사하고, 주기 순회({@link #sweepExpired})가 나머지를 걷는다. 사용자 표면(DATA)은 사용자 전원이 열 수
 * 있어 session 수가 적다고 기댈 수 없다 — 수량 상한은 없고, 수를 묶는 것은 TTL 과 이 순회다.
 *
 * <p><b>session 이 죽으면 그 session 의 SSE 스트림도 닫는다</b>({@link McpServerStreamStore}). 스트림은 session 에
 * 매달린 자원인데 회수 경로가 없으면 emitter 자신의 timeout(기본 30분)까지 살아남아, 그동안 프록시
 * 쪽 커넥션까지 함께 붙잡는다.
 *
 * <p>{@code @ConditionalOnProperty} 로 게이트 — {@code quvi.mcp-server.enabled=true} 일 때만 bean 등록.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
public class McpSessionStore {

    private final Map<String, McpSession> sessions = new ConcurrentHashMap<>();
    // 배포가 하루를 넘겨 두 instance 를 바꿔 끼우지 않는다 — 그보다 오래된 이름은 다시 initialize 하게 둔다.
    static final long ADOPT_WITHIN_MS = 24 * 60 * 60_000L;

    private final McpServerStreamStore streamStore;
    // null 이면 이름이 곧 session id 다 — 이어받지 않는다.
    private final McpSessionTicket tickets;
    private final long ttlMs;
    private final Clock clock;

    @Autowired
    public McpSessionStore(
            McpServerStreamStore streamStore,
            McpSessionTicket tickets,
            @Value("${quvi.mcp-server.session-ttl-seconds:3600}") long ttlSeconds) {
        this(streamStore, tickets, ttlSeconds, Clock.systemUTC());
    }

    public McpSessionStore(McpServerStreamStore streamStore, long ttlSeconds) {
        this(streamStore, ttlSeconds, Clock.systemUTC());
    }

    McpSessionStore(McpServerStreamStore streamStore, long ttlSeconds, Clock clock) {
        this(streamStore, null, ttlSeconds, clock);
    }

    McpSessionStore(McpServerStreamStore streamStore, McpSessionTicket tickets, long ttlSeconds, Clock clock) {
        this.tickets = tickets;
        this.streamStore = streamStore;
        this.ttlMs = ttlSeconds * 1000L;
        this.clock = clock;
    }

    /** 새 session. 응답 헤더로 발급하는 이름은 {@link #nameFor} 가 정한다. */
    public McpSession create(McpSurface surface, String userId, Long universeId) {
        return create(surface, userId, universeId, false);
    }

    /** {@code tokenBound} 면 OAuth access token 으로 열린 session — 이후 호출도 매번 token 을 실어야 신원이 선다. */
    public McpSession create(McpSurface surface, String userId, Long universeId, boolean tokenBound) {
        long now = clock.millis();
        String sessionId = UUID.randomUUID().toString();
        McpSession session = new McpSession(sessionId, surface, userId, universeId, tokenBound, now);
        sessions.put(sessionId, session);
        log.info("MCP forward session 생성 (surface={}, userId={}, universeId={}, token={}, sessionId=set)",
                surface, userId, universeId, tokenBound);
        return session;
    }

    /** 연결이 다 정해진 session 의 이름 — {@code Mcp-Session-Id} 로 발급한다. Branch·version 을 싣기 때문에 그것들을 정한 뒤에 부른다. */
    public String nameFor(McpSession session) {
        if (tickets != null) {
            session.setWireId(tickets.issue(session));
        }
        return session.getWireId();
    }

    /**
     * 다른 instance 가 연 session 을 여기에 다시 세운다 — 이 사람·표면·Universe·Branch 의 연결일 때만. 그 밖은 empty 라 client 가 새로 연다.
     *
     * <p>계약: {@code userId} 는 이 요청의 token 이 세운 사람이다. {@code prepare} 가 false 면(branch pin 을 읽지 못함) 세우지 않는다.
     */
    public Optional<McpSession> adopt(String wireId, McpSurface surface, String userId, Long universeId,
                                      McpBranchRead.Pin branch, String branchNamed, Predicate<McpSession> prepare) {
        if (tickets == null) {
            return Optional.empty();
        }
        long now = clock.millis();
        McpSessionTicket.Ticket t = tickets.open(wireId).orElse(null);
        if (t == null || t.surface() != surface || !t.isOf(userId) || !Objects.equals(t.universeId(), universeId)
                || !Objects.equals(t.branchNamed(), branch == null ? null : branchNamed)
                || now - t.createdAtMs() > ADOPT_WITHIN_MS) {
            return Optional.empty();
        }
        McpSession session = new McpSession(t.sessionId(), surface, userId, universeId, true, now);
        session.setWireId(wireId);
        session.readBranch(branch, branchNamed);
        session.setNegotiatedProtocolVersion(t.protocolVersion());
        session.setClientInfo(t.clientInfo());
        // 연 지 몇 초째에 이어받았는가로 자리를 가른다 — 1초에 결과 1000개를 내지 않는 한 어느 instance 의 번호와도 겹치지 않는다.
        session.numberResultsFrom((int) (Math.max(0, now - t.createdAtMs()) / 1000 + 1) * 1000);
        if (!prepare.test(session)) {
            return Optional.empty();
        }
        // 같은 session 의 요청 둘이 함께 오면 먼저 선 쪽을 함께 쓴다.
        McpSession earlier = sessions.putIfAbsent(t.sessionId(), session);
        if (earlier != null) {
            return Optional.of(earlier);
        }
        log.info("MCP forward session 이어받음 — 다른 instance 가 연 것 (surface={}, userId={}, 연 지 {}초)",
                surface, userId, (now - t.createdAtMs()) / 1000);
        return Optional.of(session);
    }

    // 이름에서 이 instance 의 자리를 찾는다. 서명이 틀린 이름은 자리가 있어도 찾지 못한다.
    private McpSession find(String wireId) {
        McpSession plain = sessions.get(wireId);
        if (plain != null) {
            return plain;
        }
        return tickets == null ? null : tickets.open(wireId).map(t -> sessions.get(t.sessionId())).orElse(null);
    }

    /**
     * 표면을 지정해 조회 — {@link #get} 에 더해 session 이 <b>그 표면에서 열렸는지</b>까지 본다. 다른
     * 표면의 session 이면 empty 라 컨트롤러가 404 를 내고, client 는 규약대로(서버는 언제든 session 을 종료할 수
     * 있고 client 는 새 session 을 연다) 그 경로에서 다시 {@code initialize} 해 자가 치유한다.
     *
     * <p>표면을 안 보면 다른 표면의 session id 로 {@code /mcp/data} 도구를 부를 수 있게 된다 —
     * 신원은 같아도 pin·카탈로그가 다른 표면이라 섞이면 안 된다.
     */
    public Optional<McpSession> get(String sessionId, McpSurface surface) {
        // 표면은 peek 로 먼저 가린다 — get 은 시계를 돌리므로, 다른 표면 경로로 온 요청이 404 를 받으면서도 그 session(과
        // 수신 스트림)을 살려 둔다. 운영자 경로에선 신원 확인보다 앞서 닿아 자격 없는 요청으로도 된다.
        if (peek(sessionId).filter(s -> s.getSurface() != surface).isPresent()) {
            return Optional.empty();
        }
        return get(sessionId).filter(s -> s.getSurface() == surface);
    }

    /** session 조회 — 만료면 evict 후 empty. 유효하면 lastAccess 갱신. */
    public Optional<McpSession> get(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return Optional.empty();
        }
        McpSession session = find(sessionId);
        if (session == null) {
            return Optional.empty();
        }
        long now = clock.millis();
        if (isExpired(session, now)) {
            sessions.remove(session.getSessionId());
            streamStore.close(session.getSessionId());
            log.info("MCP forward session 만료 evict (userId={})", session.getUserId());
            return Optional.empty();
        }
        session.touch(now);
        return Optional.of(session);
    }

    /**
     * 진단용 조회 — {@link #get} 과 달리 {@code lastAccess} 를 갱신하지도, 만료 session 을 evict 하지도
     * 않는다. 에러 로그를 찍는 경로에서 session 수명을 바꿔버리면 그 로그가 원인을 가린다.
     */
    public Optional<McpSession> peek(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(find(sessionId));
    }

    /** 명시 종료(detach) — session 상태 제거. working branch 자체는 영속. */
    public void remove(String sessionId) {
        if (sessionId != null) {
            McpSession removed = sessions.remove(sessionId);
            if (removed != null) {
                streamStore.close(sessionId);
                log.info("MCP forward session detach (userId={})", removed.getUserId());
            }
        }
    }

    private boolean isExpired(McpSession session, long now) {
        return now - session.getLastAccessMs() > ttlMs;
    }

    // 회수를 initialize 에 걸면 다시 조회되지 않는 만료 session(과 그 SSE 스트림)이 다음 initialize 까지 남고,
    // initialize 마다 전수 순회를 치른다. 상한도 두지 않는다 — 넘칠 때 오래된 것을 지우면 살아 있는 client 가
    // 404 → 재-initialize 로 또 하나를 밀어내는 되먹임이 돈다(스트림 상한이 같은 이유로 걷혔다).
    @Scheduled(fixedDelayString = "${quvi.mcp-server.session-sweep-ms:60000}")
    public void sweepExpired() {
        long now = clock.millis();
        sessions.values().removeIf(s -> {
            if (!isExpired(s, now)) {
                return false;
            }
            streamStore.close(s.getSessionId());
            log.info("MCP forward session 만료 evict (userId={})", s.getUserId());
            return true;
        });
    }
}
