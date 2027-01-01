package com.daquv.quviagent.session;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpResponse;
import java.util.List;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.BackgroundTask;
import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.InstanceRole;
import com.daquv.quviagent.coordination.LeaseService;
import com.daquv.quviagent.coordination.PeerForward;
import com.daquv.quviagent.session.SessionService.Rejected;
import com.daquv.quviagent.session.SessionService.Said;
import com.daquv.quviagent.store.SessionStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;

/**
 * 두 인스턴스가 한 DB 를 함께 쓰는 동안 한 대화의 턴이 한 곳에서만 돌게 하고, 다른 인스턴스에서 도는 턴에 할 일을 그쪽에 시킨다. 인스턴스가
 * 하나인 배포에는 없다.
 */
@Slf4j
final class TurnPlace {

    static final String PATH = "/internal/instance/sessions/";
    // 턴을 여는 동안 늘려 가며 쥔다 — 샌드박스의 이미지를 내려받으면 이보다 오래 걸린다. 쥔 채 죽으면 그 대화는 이만큼 새 턴을 받지 못한다.
    private static final long LEASE_SECONDS = 120;
    // 스스로 다시 하는 쪽이 기다리는 시간.
    static final Duration SHORT_WAIT = Duration.ofSeconds(5);
    // 다시 보낼 사람이 있는 말은 여는 일이 끝나기를, 길어도 쥔 채 죽은 자리가 풀릴 때까지 기다린다. 앞단이 답을 기다리는 시간(5분)보다 짧아야 한다.
    static final Duration WORDS_WAIT = Duration.ofSeconds(LEASE_SECONDS + 5);
    private static final long TOLD_WAIT_MS = 1_000;
    private static final long RECORDED_CHECK_MS = 200;
    private static final long RECORDED_CHECK_AFTER_FAILURE_MS = 5_000;
    private static final Duration LET_GO_WAIT = Duration.ofSeconds(15);

    private final InstanceRole role;
    private final LeaseService leases;
    private final SessionStore store;
    private final AgentInstance self;
    private final PeerForward peers;
    private final ObjectMapper json;
    private final String key;
    private final long leaseSeconds;
    // 여는 동안 온 말은 온 차례대로 합류한다.
    private final Map<String, ReentrantLock> lines = new ConcurrentHashMap<>();
    // 둘 — watch 의 일이 늦어져도 쥔 자리는 제때 늘린다.
    private final ScheduledExecutorService releases = Executors.newScheduledThreadPool(2, r -> {
        Thread t = new Thread(r, "turn-place");
        t.setDaemon(true);
        return t;
    });

    TurnPlace(InstanceRole role, LeaseService leases, SessionStore store, AgentInstance self, PeerForward peers,
              ObjectMapper json, String key) {
        this(role, leases, store, self, peers, json, key, LEASE_SECONDS);
    }

    TurnPlace(InstanceRole role, LeaseService leases, SessionStore store, AgentInstance self, PeerForward peers,
              ObjectMapper json, String key, long leaseSeconds) {
        this.role = role;
        this.leases = leases;
        this.store = store;
        this.self = self;
        this.peers = peers;
        this.json = json;
        this.key = key;
        this.leaseSeconds = leaseSeconds;
    }

    void watch(Runnable stopTurnsCutElsewhere, long everyMs) {
        releases.scheduleWithFixedDelay(() -> {
            try {
                stopTurnsCutElsewhere.run();
            } catch (RuntimeException e) {
                log.warn("[instance] turns cut elsewhere were not looked at: {}", e.toString());
            }
        }, everyMs, everyMs, TimeUnit.MILLISECONDS);
    }

    /** 그 대화의 턴을 지금 돌리는, 이 프로세스가 아닌 살아 있는 프로세스. */
    Optional<AgentInstance> elsewhere(String sessionId) {
        return store.runningOn(sessionId).filter(o -> !mine(o));
    }

    /** 그 대화의 마지막 턴을 돌린, 이 프로세스가 아닌 프로세스가 살아 있다 — 열린 세션과 거기서 도는 것은 그쪽이 쥐고 있다. */
    boolean heldElsewhere(String sessionId) {
        return holder(sessionId).isPresent();
    }

    /** {@link #heldElsewhere} 의 그 프로세스. */
    Optional<AgentInstance> holder(String sessionId) {
        return store.lastRunOn(sessionId).filter(o -> !mine(o))
                .filter(o -> role.addressOf(o.instanceId(), o.bootId()).isPresent());
    }

    /** 어느 인스턴스도 이 대화의 턴을 열지 못하는 동안 {@code work} 를 한다. 누가 여는 중이면 하지 않고 빈 값이다. */
    <T> Optional<T> whileNoneOpens(String sessionId, Supplier<T> work) {
        String lease = lease(sessionId);
        if (!leases.tryAcquire(lease, leaseSeconds)) {
            return Optional.empty();
        }
        try {
            return Optional.of(work.get());
        } finally {
            leases.release(lease);
        }
    }

    private static String lease(String sessionId) {
        return "turn:" + (sessionId.length() <= 100 ? sessionId : sessionId.hashCode() + sessionId.substring(0, 80));
    }

    private boolean mine(AgentInstance o) {
        return o.instanceId().equals(self.instanceId()) && o.bootId().equals(self.bootId());
    }

    /**
     * 이 대화의 턴을 여기서 연다 — 누가 여는 중이면 {@code wait} 까지 기다렸다가 선 턴에 합류한다. 턴의 줄은 {@code open} 이 돌아온 조금
     * 뒤에야 DB 에 서므로 줄이 설 때까지 자리를 쥔다.
     *
     * @param runningHere 이 프로세스에서 그 대화의 턴이 도는가
     * @param joinThere   다른 인스턴스에서 도는 턴에 합류하는 일. null 이면 그때 거절한다
     */
    Said open(String sessionId, BooleanSupplier runningHere, Supplier<Said> open, Duration wait,
              Function<AgentInstance, Said> joinThere) {
        ReentrantLock line = lines.computeIfAbsent(sessionId, id -> new ReentrantLock(true));
        if (!line.isLocked() && runningHere.getAsBoolean()) {
            return open.get();
        }
        long from = System.nanoTime();
        try {
            if (!line.tryLock(wait.toNanos(), TimeUnit.NANOSECONDS)) {
                throw refused(sessionId, from, "a turn is still being opened on this instance");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw refused(sessionId, from, "interrupted");
        }
        try {
            return openInLine(sessionId, runningHere, open, from, from + wait.toNanos(), joinThere);
        } finally {
            line.unlock();
        }
    }

    private Said openInLine(String sessionId, BooleanSupplier runningHere, Supplier<Said> open, long from, long deadline,
                            Function<AgentInstance, Said> joinThere) {
        String lease = lease(sessionId);
        boolean held = false;
        while (!runningHere.getAsBoolean() && !(held = leases.tryAcquire(lease, leaseSeconds))) {
            if (System.nanoTime() - deadline > 0) {
                throw refused(sessionId, from, leases.isHeldBySelf(lease) ? "its place is still held on this instance"
                        : "its place is still held on another instance");
            }
            pause(sessionId, from);
        }
        long waited = waitedMs(from);
        if (waited >= TOLD_WAIT_MS) {
            log.info("[instance] words to {} waited {}ms for the turn being opened", sessionId, waited);
        }
        if (!held) {
            return open.get();
        }
        ScheduledFuture<?> renewal = keepRenewing(sessionId, lease);
        AgentInstance there;
        boolean keep = false;
        try {
            there = elsewhere(sessionId).orElse(null);
            if (there == null) {
                lastOneLetsGo(sessionId);
                Said said = open.get();
                keep = runningHere.getAsBoolean() && store.runningOn(sessionId).isEmpty();
                return said;
            }
        } finally {
            if (keep) {
                releaseOnceRecorded(sessionId, lease, runningHere, renewal, RECORDED_CHECK_MS);
            } else {
                renewal.cancel(false);
                leases.release(lease);
            }
        }
        if (joinThere == null) {
            throw refused(sessionId, from, "its turn runs on " + there.instanceId());
        }
        return joinThere.apply(there);
    }

    private static long waitedMs(long from) {
        return (System.nanoTime() - from) / 1_000_000L;
    }

    private static Rejected refused(String sessionId, long from, String why) {
        log.warn("[instance] words to {} were refused after {}ms: {}", sessionId, waitedMs(from), why);
        return busy();
    }

    private ScheduledFuture<?> keepRenewing(String sessionId, String lease) {
        long everyMs = leaseSeconds * 1_000 / 4;
        return releases.scheduleWithFixedDelay(() -> {
            try {
                leases.tryRenew(lease, leaseSeconds);
            } catch (RuntimeException e) {
                // 던지면 다음 차례가 없다 — 만료 전에 몇 번 더 해 본다.
                log.warn("[instance] the place of {} was not renewed: {}", sessionId, e.toString());
            }
        }, everyMs, everyMs, TimeUnit.MILLISECONDS);
    }

    private void releaseOnceRecorded(String sessionId, String lease, BooleanSupplier runningHere,
                                     ScheduledFuture<?> renewal, long afterMs) {
        releases.schedule(() -> {
            long next = RECORDED_CHECK_MS;
            try {
                if (!runningHere.getAsBoolean() || store.runningOn(sessionId).isPresent()) {
                    renewal.cancel(false);
                    leases.release(lease);
                    return;
                }
            } catch (RuntimeException e) {
                if (renewal.isCancelled()) {
                    log.warn("[instance] the place of {} is left to its expiry: {}", sessionId, e.toString());
                    return;
                }
                log.warn("[instance] whether the turn of {} is recorded was not read: {}", sessionId, e.toString());
                next = RECORDED_CHECK_AFTER_FAILURE_MS;
            }
            releaseOnceRecorded(sessionId, lease, runningHere, renewal, next);
        }, afterMs, TimeUnit.MILLISECONDS);
    }

    private static void pause(String sessionId, long from) {
        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw refused(sessionId, from, "interrupted");
        }
    }

    // 앞 턴을 돌린 인스턴스에 이 대화의 세션이 쉬는 채 열려 있을 수 있다. 못 물어도 연다 — 그쪽이 죽었으면 그 세션도 끝났다.
    private void lastOneLetsGo(String sessionId) {
        AgentInstance last = store.lastRunOn(sessionId).filter(o -> !mine(o)).orElse(null);
        URI peer = last == null ? null : role.addressOf(last.instanceId(), last.bootId()).orElse(null);
        if (peer == null) {
            return;
        }
        try {
            peers.post(peer, PATH + sessionId + "/let-go", key, "{}", LET_GO_WAIT);
        } catch (IOException e) {
            log.warn("[instance] {} was not asked to let go of {}: {}", last.instanceId(), sessionId, e.toString());
        }
    }

    static Rejected busy() {
        return new Rejected("session.busy", "an earlier request of this conversation is still being taken; try again in a minute");
    }

    // ===== 다른 인스턴스의 턴에 시키기 — 사람의 요청은 HTTP 그대로 넘어가므로 여기로 오는 것은 에이전트의 도구와 방을 닫는 일이다 =====

    /** 도는 턴에만 합류한다 — 그 사이 끝났으면 {@code session.busy} 다. 새 턴은 여는 쪽에서 연다. */
    Said join(AgentInstance owner, String sessionId, String person, String text, List<String> attachments) {
        return join(owner, sessionId, person, text, attachments, false);
    }

    /** @param byClient 바깥 에이전트가 그 사람의 이름으로 하는 말 */
    Said join(AgentInstance owner, String sessionId, String person, String text, List<String> attachments,
              boolean byClient) {
        JsonNode said = ask(owner, sessionId, "join", Map.of("person", person, "text", text,
                "attachments", attachments == null ? List.of() : attachments, "byClient", byClient));
        return new Said(said.path("workflowId").asText(), said.path("mode").asText());
    }

    void interrupt(AgentInstance owner, String sessionId, String person) {
        ask(owner, sessionId, "interrupt", Map.of("person", person));
    }

    /** {@link #interrupt} 와 달리 사람을 싣지 않는다 — 공지방을 닫는 사람은 그 방의 참가자가 아닐 수 있다. */
    void stop(AgentInstance owner, String sessionId) {
        ask(owner, sessionId, "stop", Map.of());
    }

    void answer(AgentInstance owner, String sessionId, String person, String questionId, Answer answer) {
        ask(owner, sessionId, "answer", Map.of("person", person, "questionId", questionId, "answer", answer));
    }

    SessionService.WaitingWords waiting(AgentInstance owner, String sessionId, String person) {
        JsonNode told = ask(owner, sessionId, "waiting", Map.of("person", person));
        List<String> texts = new ArrayList<>();
        told.path("texts").forEach(t -> texts.add(t.asText()));
        List<String> spoken = new ArrayList<>();
        told.path("spoken").forEach(t -> spoken.add(t.asText()));
        List<List<String>> attachments = new ArrayList<>();
        told.path("attachments").forEach(names -> {
            List<String> of = new ArrayList<>();
            names.forEach(n -> of.add(n.asText()));
            attachments.add(of);
        });
        return new SessionService.WaitingWords(texts, told.path("withdrawable").asBoolean(false), spoken, attachments);
    }

    boolean withdraw(AgentInstance owner, String sessionId, String person, String text) {
        return ask(owner, sessionId, "withdraw", Map.of("person", person, "text", text)).path("withdrawn").asBoolean(false);
    }

    boolean sendNow(AgentInstance owner, String sessionId, String person) {
        return ask(owner, sessionId, "send-now", Map.of("person", person)).path("sent").asBoolean(false);
    }

    BackgroundTask.Running background(AgentInstance owner, String sessionId, String person) {
        return json.convertValue(ask(owner, sessionId, "background", Map.of("person", person)), BackgroundTask.Running.class);
    }

    SessionService.StoppedWork stopBackground(AgentInstance owner, String sessionId, String person, List<String> taskIds) {
        return json.convertValue(ask(owner, sessionId, "stop-background", Map.of("person", person, "taskIds", taskIds)),
                SessionService.StoppedWork.class);
    }

    private JsonNode ask(AgentInstance owner, String sessionId, String what, Map<String, Object> body) {
        URI peer = role.addressOf(owner.instanceId(), owner.bootId()).orElseThrow(TurnPlace::busy);
        try {
            HttpResponse<String> answer = peers.post(peer, PATH + sessionId + "/" + what, key, json.writeValueAsString(body));
            JsonNode said = json.readTree(answer.body());
            if (answer.statusCode() / 100 != 2) {
                throw new Rejected(said.path("code").asText("session.busy"), said.path("message").asText("refused"));
            }
            return said;
        } catch (IOException e) {
            log.warn("[instance] {} of {} did not reach {}: {}", what, sessionId, owner.instanceId(), e.toString());
            throw busy();
        }
    }

    void stop() {
        releases.shutdownNow();
    }
}
