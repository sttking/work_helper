package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.federation.FederationQueryExecutor.FederationException;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.service.report.ReportRefreshSchedule;
import com.daquv.quvi.service.scheduler.OwnThreadTick;
import com.daquv.quvi.service.scheduler.SchedulerLockService;
import com.daquv.quvi.util.ProductZone;
import jakarta.annotation.PreDestroy;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * MCP Event 확인 tick — 기본 꺼짐. 확인할 때가 된 구독마다 event 조건 SQL 을 <b>그 구독한 사람의 신원으로</b> 한 번 돌려 알릴지 정하고,
 * 알림을 구독 칸에 쌓은 뒤 열린 push 스트림과 발송 통로로 내보낸다. LLM 은 부르지 않는다.
 *
 * <p><b>한 번에 한 instance 만 돈다</b> — DB 의 lease 를 잡고, 구독 하나를
 * 확인할 때마다 lease 를 늘린다. 늘리지 못하면(lease 가 만료돼 다른 instance 가 인계했다) 그 자리에서 멈춘다 — "이미 확인했나·이미
 * 알렸나" 는 이 JVM 의 기억이 아니라 구독 칸의 상태(마지막 확인 시각, 쌓인 알림, 보낸 자리)가 정한다.
 */
@Slf4j
@Service
public class McpEventDispatcher {

    /** 알림 하나를 보내 보는 횟수 — 넘으면 그 알림은 포기하고 다음으로 간다. */
    static final int MAX_ATTEMPTS = 4;
    static final List<Duration> BACKOFF = List.of(Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(10));
    static final String NO_ACCOUNT = "skipped: the subscriber's account no longer exists or has no role";
    static final String LEFT_UNIVERSE = "skipped: the subscriber no longer belongs to this event's Universe";
    static final String UNEXPECTED_FAILURE = "unexpected error — the server log has the details";
    /** 끊긴 구독의 표시(다음 요청에 거절을 한 번 주는 것)가 남는 시간. */
    static final Duration CUT_MARK_TTL = Duration.ofDays(7);
    // cron 은 KST 벽시계다 — 다른 cron(Conversation Trigger 등)과 같다. 호스트 시간대를 따르면 시계가 KST 가 아닌 서버에서 같은 cron 이 다른 시각에 돈다.
    static final ZoneId KST = ProductZone.ZONE;

    private final UniverseRepository universeRepository;
    private final SchedulerLockService lockService;
    private final InstanceIdProvider instanceIdProvider;
    private final long leaseSeconds;
    private final McpEventStore store;
    private final McpEventEvaluator evaluator;
    private final McpEventStreams streams;
    private final List<McpEventDelivery> deliveries;
    private final SettingService settingService;
    private final UserRoleService userRoleService;
    private final boolean enabled;
    private final OwnThreadTick thread = new OwnThreadTick("mcp-event");

    public McpEventDispatcher(UniverseRepository universeRepository, SchedulerLockService lockService,
                              InstanceIdProvider instanceIdProvider, McpEventStore store, McpEventEvaluator evaluator,
                              McpEventStreams streams, List<McpEventDelivery> deliveries, SettingService settingService,
                              UserRoleService userRoleService,
                              @Value("${quvi.mcp-event.enabled:false}") boolean enabled,
                              @Value("${quvi.mcp-event.lease-seconds:300}") long leaseSeconds) {
        this.universeRepository = universeRepository;
        this.lockService = lockService;
        this.instanceIdProvider = instanceIdProvider;
        this.leaseSeconds = Math.max(60, leaseSeconds);
        this.store = store;
        this.evaluator = evaluator;
        this.streams = streams;
        this.deliveries = deliveries;
        this.settingService = settingService;
        this.userRoleService = userRoleService;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${quvi.mcp-event.tick-interval-ms:60000}",
            initialDelayString = "${quvi.mcp-event.tick-interval-ms:60000}")
    public void tick() {
        if (!enabled) return;
        thread.submit(() -> runTick(Instant.now()));
    }

    @PreDestroy
    void shutdown() {
        thread.close();
    }

    void runTick(Instant now) {
        String instance = instanceIdProvider.get();
        if (!lockService.tryAcquire(SchedulerLock.LOCK_MCP_EVENT, instance, leaseSeconds)) {
            return; // 다른 instance 가 이번 tick 을 돌고 있다.
        }
        try {
            for (Long universeId : Universe.writableIds(universeRepository.findAll())) {
                Map<String, McpEventCondition> conditions;
                try {
                    conditions = store.readableConditions(universeId).stream()
                            .collect(Collectors.toMap(McpEventCondition::getId, Function.identity(), (a, b) -> a));
                } catch (Exception e) {
                    // 읽지 못한 목록을 "조건이 없다" 로 접으면 이 Universe 의 구독이 전부 NotFound 로 끝난다 — 이번 tick 은 건너뛴다.
                    log.warn("[mcp-event] 조건 목록을 읽지 못해 이 Universe 는 이번 tick 을 건너뛴다 (universeId={}): {}",
                            universeId, e.toString());
                    continue;
                }
                List<McpEventSubscription> subscriptions;
                try {
                    subscriptions = store.subscriptions(universeId);
                } catch (Exception e) {
                    log.warn("[mcp-event] 구독 목록을 읽지 못해 이 Universe 는 이번 tick 을 건너뛴다 (universeId={}): {}",
                            universeId, e.toString());
                    continue;
                }
                for (McpEventSubscription s : subscriptions) {
                    if (!lockService.tryRenew(SchedulerLock.LOCK_MCP_EVENT, instance, leaseSeconds)) {
                        log.info("[mcp-event] lease 를 잃어 이번 tick 을 멈춘다 — 다른 instance 가 이어 돈다");
                        return;
                    }
                    try {
                        step(conditions.get(s.getConditionId()), s, now);
                    } catch (Exception e) {
                        log.warn("[mcp-event] 구독 처리 실패 (subscription={})", s.getId(), e);
                    }
                }
            }
        } finally {
            lockService.release(SchedulerLock.LOCK_MCP_EVENT, instance);
        }
    }

    private void step(McpEventCondition c, McpEventSubscription s, Instant now) {
        if (s.getCutAt() != null) {
            // s 는 tick 이 Universe 를 시작할 때 읽은 사본이다 — 그 사이 client 가 거절을 받고 같은 키로 다시 구독했으면 그 새 구독은 남긴다.
            if (cutMarkLapsed(s, now)) store.deleteIf(s.getUniverseId(), s.getId(), latest -> cutMarkLapsed(latest, now));
            return;
        }
        if (expired(s, now)) {
            // s 는 tick 이 Universe 를 시작할 때 읽은 사본이다 — 그 사이 poll·stream 이 읽어 기한을 늘렸으면 남기고 다음 tick 에 확인한다.
            if (store.deleteIf(s.getUniverseId(), s.getId(), latest -> expired(latest, now))) {
                log.info("[mcp-event] 만료된 구독을 지웠다 (subscription={}, mode={})", s.getId(), s.getMode());
            }
            return;
        }
        if (c == null) {
            end(s, McpEventException.NOT_FOUND, "The event was removed");
            return;
        }
        if (c.isEnabled() && isDue(c, s.getLastCheckAt(), now, KST)) {
            uncutLatest(s).flatMap(latest -> check(c, latest, now))
                    .ifPresent(occurrence -> streams.publish(s, occurrence));
        }
        // 꺼진 조건도 이미 쌓인 알림은 보낸다 — 끄기는 확인만 멈춘다. 붙잡아 두면 다시 켤 때 끝난 지 오래인 상태가 먼저 나간다.
        if (s.getMode() == McpEventSubscription.Mode.WEBHOOK || s.getMode() == McpEventSubscription.Mode.RECIPIENT) {
            store.subscription(s.getUniverseId(), s.getId()).filter(latest -> latest.getCutAt() == null)
                    .ifPresent(latest -> deliver(latest, now));
        }
    }

    // s 는 tick 이 Universe 를 시작할 때 읽은 사본이다 — 앞 구독들의 확인(SQL)이 도는 사이 운영자가 끊었거나, poll·stream 이 그 사람의
    // token 이 새로 실어 온 Request Attribute 를 남겼을 수 있다. 끊긴 구독은 확인하지 않고, 확인은 지금 저장된 사본으로 돈다 — s 로 돌면
    // 그새 좁아진 사람에게 예전의 넓은 Request Attribute 로 알림을 쌓는다.
    private Optional<McpEventSubscription> uncutLatest(McpEventSubscription s) {
        return store.subscription(s.getUniverseId(), s.getId()).filter(latest -> latest.getCutAt() == null);
    }

    private static boolean cutMarkLapsed(McpEventSubscription s, Instant now) {
        return s.getCutAt() != null && s.getCutAt().plus(CUT_MARK_TTL).isBefore(now);
    }

    private static boolean expired(McpEventSubscription s, Instant now) {
        return s.getExpiresAt() != null && s.getExpiresAt().isBefore(now);
    }

    /** 이 조건의 주기로 보아 확인할 때인가. 처음이면 늘 그렇다. cron 의 시각은 {@code zone} 의 벽시계로 읽는다. */
    public static boolean isDue(McpEventCondition c, Instant lastCheckAt, Instant now, ZoneId zone) {
        if (lastCheckAt == null) return true;
        if (c.getEveryMinutes() != null) {
            return !now.isBefore(lastCheckAt.plus(Duration.ofMinutes(c.getEveryMinutes())));
        }
        LocalDateTime next = ReportRefreshSchedule.nextFire(c.getCron(), LocalDateTime.ofInstant(lastCheckAt, zone));
        return next != null && !now.isBefore(next.atZone(zone).toInstant());
    }

    /**
     * 한 번 확인한다 — 구독할 때 남긴 사람의 신원으로. 그 사람이 그 Universe 를 떠났거나 계정·역할을 잃었으면 돌리지 않고 사유를
     * 남긴다(다시 서면 다음 확인이 돈다). 돌리지 못한 것은 "조건 확인 실패" 이지 "안 맞음" 이 아니다 — 상태를 옮기지 않고 알리지 않는다.
     *
     * @return 새로 쌓은 알림
     */
    Optional<McpEventSubscription.Occurrence> check(McpEventCondition c, McpEventSubscription s, Instant now) {
        String skipped = null;
        Authentication person = userRoleService.authenticationOf(s.getUserId()).orElse(null);
        if (person == null || person.getAuthorities().isEmpty()) {
            skipped = NO_ACCOUNT;
        } else if (!Objects.equals(settingService.universeIdOf(s.getUserId()), s.getUniverseId())) {
            skipped = LEFT_UNIVERSE;
        }
        McpEventJudge.Outcome outcome = null;
        String failure = skipped;
        boolean incident = false;
        if (skipped == null) {
            try {
                String sql = McpEventSql.bind(c.getSql(), c.getParameters(), s.getArguments());
                outcome = evaluator.run(s.getUserId(), c.getUniverseSourceId(), sql, s.getRequestAttributes(),
                        "mcp-event-" + s.getId());
            } catch (Exception e) {
                failure = refusalOf(e);
                if (failure == null) {
                    // tick 은 요청 밖이라 이어 줄 요청 ID 가 없다 — 사유와 원문을 남긴 이 log 줄을 잇는 ID 를 여기서 만든다.
                    String errorId = AgentExceptions.newReferenceId();
                    log.error("[mcp-event] 조건 확인 실패 (subscription={}, errorId={})", s.getId(), errorId, e);
                    failure = unexpectedFailure(errorId);
                    incident = true;
                }
            }
        }
        if (outcome == null) {
            String reason = failure;
            String[] before = new String[1];
            store.change(s.getUniverseId(), s.getId(), x -> {
                before[0] = x.getLastCheckError();
                x.setLastCheckAt(now);
                x.setLastCheckError(reason);
            });
            if (incident) return Optional.empty(); // 원문은 위 ERROR 줄에 있다 — 확인마다 새 ID 라 아래처럼 접을 수 없다.
            // 사유가 바뀔 때만 INFO — 같은 사유는 구독 칸이 이미 보여 주고, 만료가 없는 recipient 구독은 주기마다 같은 줄을 쌓는다.
            if (Objects.equals(before[0], reason)) {
                log.debug("[mcp-event] 조건 확인 실패 (subscription={}): {}", s.getId(), reason);
            } else {
                log.info("[mcp-event] 조건 확인 실패 (subscription={}): {}", s.getId(), reason);
            }
            return Optional.empty();
        }
        McpEventJudge.Outcome checked = outcome;
        McpEventSubscription.Occurrence[] added = new McpEventSubscription.Occurrence[1];
        store.change(s.getUniverseId(), s.getId(), x -> {
            // c 는 tick 이 Universe 를 시작할 때 읽은 사본이다 — 그 사이 키 칸이나 알림 방식의 고침이 승인됐으면 결과를 버린다. 옛 정의로
            // 판정하면 rebaseline 표시를 써 버리고 옛 키를 다시 기억해, 다음 확인이 지금 행을 전부 새 행으로 알린다. 확인 시각도 옮기지
            // 않아 다음 tick 이 새 정의로 바로 확인한다. 승인도 같은 락을 잡으므로 여기서 읽은 정의는 저장이 끝날 때까지 바뀌지 않는다.
            if (!stillJudgedAlike(c, s.getUniverseId())) {
                log.info("[mcp-event] 확인하는 사이 조건이 고쳐져 결과를 버린다 (subscription={})", s.getId());
                return;
            }
            x.setLastCheckAt(now);
            x.setLastRowCount(checked.rows().size());
            try {
                McpEventJudge.judge(c, x, checked).ifPresent(data -> added[0] = append(x, data, now));
                x.setLastCheckError(null);
            } catch (IllegalArgumentException e) {
                x.setLastCheckError(e.getMessage());
            }
        });
        return Optional.ofNullable(added[0]);
    }

    private boolean stillJudgedAlike(McpEventCondition c, Long universeId) {
        return store.readableConditions(universeId).stream().filter(x -> Objects.equals(x.getId(), c.getId())).findFirst()
                .map(approved -> McpEventJudge.sharesMemory(c, approved)).orElse(false);
    }

    // 사유는 MCP Event 화면에 그대로 나간다 — 운영자가 고칠 거절(제품의 문장, 인자 거절, Query Guard 의 차단, 운영자가 쓴 조건 SQL 을
    // DB 가 거부한 사유)만 그대로 두고, 나머지(연결·pool·federation·driver 의 원문 — 내부 주소·경로·SQL)는 null 로 돌려 고정 문구와 오류 ID 로 바꾸게 한다.
    static String refusalOf(Throwable e) {
        if (e instanceof McpEventEvaluator.Unrunnable) return e.getMessage();
        // 한 소스 문장의 차단은 BusinessException 으로 감싸이지 않고 맨 FederationException 으로 올라온다.
        if (e instanceof FederationException blocked && blocked.getGateDecision() != null) return e.getMessage();
        String argument = GlobalExceptionHandler.argumentRefusalMessage(e);
        if (argument != null) return argument;
        return AgentExceptions.isWrittenForUser(e) ? AgentExceptions.operatorMessage(e, null) : null;
    }

    static String unexpectedFailure(String errorId) {
        return UNEXPECTED_FAILURE + " (error ID: " + errorId + ")";
    }

    static McpEventSubscription.Occurrence append(McpEventSubscription s, ObjectNode data,
                                                  Instant now) {
        long seq = s.getLastSeq() + 1;
        McpEventSubscription.Occurrence o = new McpEventSubscription.Occurrence(seq,
                "evt_" + UUID.randomUUID().toString().replace("-", ""), now, data);
        List<McpEventSubscription.Occurrence> events = new ArrayList<>(s.getEvents() == null ? List.of() : s.getEvents());
        events.add(o);
        while (events.size() > McpEventSubscriptions.RETAINED_EVENTS) events.remove(0);
        s.setEvents(events);
        s.setLastSeq(seq);
        return o;
    }

    /** 쌓였는데 아직 안 보낸 알림을 차례로 보낸다 — 다시 보낼 때가 안 됐으면 기다린다. */
    void deliver(McpEventSubscription s, Instant now) {
        if (s.getDeliveredSeq() >= s.getLastSeq()) return;
        if (s.getNextDeliveryAt() != null && now.isBefore(s.getNextDeliveryAt())) return;
        McpEventDelivery sink = deliveries.stream().filter(d -> d.handles(s)).findFirst().orElse(null);
        if (sink == null) {
            store.change(s.getUniverseId(), s.getId(), x -> x.setLastDeliveryResult("no_delivery_channel"));
            return;
        }
        for (McpEventSubscription.Occurrence o : s.getEvents()) {
            if (o.getSeq() <= s.getDeliveredSeq()) continue;
            McpEventDelivery.Result result = sink.deliver(s, o, McpEventCursor.of(s.getCreatedAt(), o.getSeq()));
            if (result.gone()) {
                store.delete(s.getUniverseId(), s.getId());
                log.info("[mcp-event] 받는 쪽이 구독을 거뒀다(410) (subscription={})", s.getId());
                return;
            }
            boolean moveOn = result.delivered() || !result.retryable() || s.getDeliveryAttempts() + 1 >= MAX_ATTEMPTS;
            store.change(s.getUniverseId(), s.getId(), x -> {
                x.setLastDeliveryAt(now);
                x.setLastDeliveryResult(result.category());
                x.setLastDeliveryDetail(result.detail());
                if (result.delivered()) {
                    x.setDeliveryFailedSince(null);
                } else if (x.getDeliveryFailedSince() == null) {
                    x.setDeliveryFailedSince(now);
                }
                if (moveOn) {
                    x.setDeliveredSeq(o.getSeq());
                    x.setDeliveryAttempts(0);
                    x.setNextDeliveryAt(null);
                } else {
                    x.setDeliveryAttempts(x.getDeliveryAttempts() + 1);
                    x.setNextDeliveryAt(now.plus(BACKOFF.get(Math.min(BACKOFF.size(), x.getDeliveryAttempts()) - 1)));
                }
            });
            if (!moveOn) return;
            if (!result.delivered()) {
                log.warn("[mcp-event] 알림을 포기했다 (subscription={}, seq={}, result={}, attempts={})",
                        s.getId(), o.getSeq(), result.category(), s.getDeliveryAttempts() + 1);
            }
            s.setDeliveredSeq(o.getSeq());
            s.setDeliveryAttempts(0);
        }
    }

    /** 구독을 끝낸다 — 받는 쪽에 알릴 수 있으면 알리고 지운다. */
    void end(McpEventSubscription s, int code, String message) {
        store.delete(s.getUniverseId(), s.getId());
        streams.terminate(s.getId(), code, message);
        deliveries.stream().filter(d -> d.handles(s)).findFirst().ifPresent(d -> d.terminated(s, code, message));
        log.info("[mcp-event] 구독을 끝냈다 (subscription={}, code={}): {}", s.getId(), code, message);
    }
}
