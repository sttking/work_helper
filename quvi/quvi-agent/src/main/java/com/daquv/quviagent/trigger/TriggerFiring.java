package com.daquv.quviagent.trigger;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.session.TriggerTurns;
import com.daquv.quviagent.store.FinishedTurns;
import com.daquv.quviagent.support.Ids;
import lombok.extern.slf4j.Slf4j;

/**
 * 사건 하나를 발화한다 — 발화 줄을 먼저 넣은 쪽만(인스턴스가 여럿이어도 사건 하나에 한 번), 그 순간의 주인으로 다시 재고, 주인의
 * 보통 대화를 하나 연다. 연 턴의 끝은 {@link #settle} 이 읽는다.
 *
 * <p>불변식: 주인의 계정을 쓸 수 없거나, 사건이 끝난 턴인데 주인이 그 턴을 읽을 수 없으면 턴을 열지 않는다(REFUSED) — 거절은
 * 트리거의 실패로 세지 않는다. 잇따른 실패 {@value TriggerService#FAILURE_LIMIT} 번이면 트리거가 꺼지고 그 까닭이 남는다.
 */
@Slf4j
final class TriggerFiring {

    /** 연 턴이 끝을 알리기를 기다리는 상한 — 넘으면 UNKNOWN 이다. */
    static final Duration WAIT_FOR_END = Duration.ofHours(2);

    /** 줄 선 사건을 한 턴이 싣는 상한 — 남은 것은 그 다음 턴이 싣는다. */
    static final int MAX_ITEMS_PER_TURN = 20;
    static final int MAX_ITEM_BYTES = 16 * 1024;
    // 턴을 연 직후에는 그 턴의 줄이 아직 저장소에 없을 수 있다 — 이만큼은 도는 것으로 본다.
    private static final Duration NOT_YET_RECORDED = Duration.ofMinutes(1);

    /** 대화를 열지 못한 발화를 다시 열기까지의 간격 — 다 쓰면 실패다. 잠깐의 장애(샌드박스·DB·재시작)를 넘길 만큼이다. */
    static final List<Duration> RETRY_AFTER = List.of(Duration.ofMinutes(1), Duration.ofMinutes(2),
            Duration.ofMinutes(5), Duration.ofMinutes(10));
    // 여는 데 이보다 오래 걸리지 않는다 — 넘도록 결과가 적히지 않았으면 적는 것이 실패했거나 여는 쪽이 멈춘 것이다.
    static final Duration WAIT_FOR_OPENING = Duration.ofMinutes(10);
    // 장애가 풀린 뒤 밀린 것이 한꺼번에 몰려 tick 을 붙들지 않게 한다 — 남은 것은 다음 tick 이 연다.
    private static final int MAX_RETRIES_PER_TICK = 20;
    private static final String REFRESH_RUNS = "the previous refresh of this app is still running";

    enum Outcome { ALREADY,
        /** 사건을 읽은 뒤에 주인이 트리거를 껐거나 지웠거나 한 번의 시각을 옮겼다 — 발화 줄도 없다. */
        LAPSED, REFUSED, SKIPPED, FAILED, STARTED, QUEUED,
        /** 대상이 끝났다는 사건이다 — 턴을 열지 않는다. 대화를 지웠거나, 지울 때를 줄에서 기다리거나, 지울 것이 없다. */
        ENDED }

    /** @param fireId {@link Outcome#ALREADY}·{@link Outcome#LAPSED} 면 null */
    record Fired(Outcome outcome, Long fireId) {
    }

    /** 주인의 대화를 여는 문 — {@link TriggerTurns}. */
    interface Turns {

        TriggerTurns.Reach reach(String sessionId, String owner);

        /** 서버가 멈춰 끊긴 그 대화의 턴을 앱이 곧 이어 가는가. */
        boolean awaitsContinuation(String sessionId);

        /**
         * 제목이 아직 {@code named} 그대로인 대화는 {@code title} 로 바꾼다.
         *
         * @param named 트리거의 이름
         * @param title 사건이 주는 제목. 없으면 null
         * @param handingOver 말을 넘기기 바로 앞에서 대화의 id 를 받는다 — 던지면 턴을 열지 않고 NotOpened 다
         * @throws TriggerTurns.Refused   턴이 서지 못했을 때
         * @throws TriggerTurns.NotOpened 턴이 서기 전에 실패했을 때. 그 밖의 예외는 턴이 섰을 수도 있다
         */
        TriggerTurns.Started next(String sessionId, String owner, long triggerId, String named, String title,
                                  String text, Consumer<String> handingOver);

        /** 대상이 끝난 대화를 지금 지울 수 있으면 지운다. */
        TriggerTurns.End end(String sessionId, String owner);

        /**
         * @param handingOver {@link #next} 의 같은 이름
         * @throws TriggerTurns.Refused   열 수 없거나 턴이 서지 못했을 때
         * @throws TriggerTurns.NotOpened 턴이 서기 전에 실패했을 때. 그 밖의 예외는 턴이 섰을 수도 있다
         */
        TriggerTurns.Started start(String owner, String ownerName, Long universeId, long triggerId, String title,
                                   String text, String orchestrator, String model, String effort,
                                   Consumer<String> handingOver);
    }

    /** 이름 하나를 쥔 쪽만 일한다 — 인스턴스를 넘어서. 못 쥐면 일하지 않고 false. */
    interface Exclusive {

        boolean run(String key, Runnable work);
    }

    /** 트리거가 실패했거나 꺼졌다고 주인의 대화에 남기는 일. */
    interface Notices {

        Notices NONE = (code, trigger, sessionId, reason) -> {
        };

        /**
         * @param code      {@link Entry.SystemMessage} 의 것
         * @param sessionId 실패한 발화의 대화. 없으면 null
         */
        void tell(String code, QuringTrigger trigger, String sessionId, String reason);
    }

    private final TriggerRecords records;
    private final Turns turns;
    private final Accounts accounts;
    private final FinishedTurns finished;
    private final Exclusive exclusive;
    private final Notices notices;
    private final Clock clock;
    private final AtomicLong queueNo = new AtomicLong();
    // 줄 하나를 열기 앞마다 묻는다 — 도는 사이 자리가 옮겨졌으면 남은 줄은 자리를 쥔 인스턴스가 잇는다.
    private BooleanSupplier serving = () -> true;

    TriggerFiring(TriggerRecords records, Turns turns, Accounts accounts, FinishedTurns finished, Exclusive exclusive,
                  Notices notices, Clock clock) {
        this.records = records;
        this.turns = turns;
        this.accounts = accounts;
        this.finished = finished;
        this.exclusive = exclusive;
        this.notices = notices;
        this.clock = clock;
    }

    void onlyWhile(BooleanSupplier serving) {
        this.serving = serving;
    }

    Fired fire(QuringTrigger trigger, TriggerSource.TriggerEvent event) {
        long triggerId = trigger.getTriggerId();
        String named = ItemPaths.key(event.item(), trigger.getEventKeyPath());
        String eventKey = named == null ? event.key() : named;
        if (records.fired(triggerId, eventKey)) {
            return new Fired(Outcome.ALREADY, null);
        }
        Optional<Account> owner = accounts.usable(trigger.getOwnerId());
        String title = ItemPaths.title(event.item(), trigger.getTitlePath());
        String target = ItemPaths.key(event.item(), trigger.getTargetKeyPath());
        boolean ends = ItemPaths.isTrue(event.item(), trigger.getEndPath());
        String refusal = refusal(owner, event);
        LocalDateTime now = LocalDateTime.now(clock);
        QuringTriggerFire.QuringTriggerFireBuilder row = QuringTriggerFire.builder().fireId(Ids.newLong())
                .triggerId(triggerId).eventKey(eventKey).firedAt(now);
        // 열지 않을 사건은 끝난 줄로 넣는다 — 넣은 뒤에 끝을 적다가 끊기면 거절한 사건이 다시 열린다.
        if (refusal != null) {
            row.status(FireStatus.REFUSED).reason(refusal).endedAt(now);
        } else if (ends && target == null) {
            row.status(FireStatus.DONE).reason("the item says its target is over but names no target").endedAt(now);
        } else {
            row.status(FireStatus.STARTED).openFailures(0).sessionTitle(title).targetKey(target).targetEnded(ends)
                    .queueNo(nextQueueNo());
        }
        Optional<QuringTriggerFire> claimed = records.claim(trigger, row.build(), event.block());
        if (claimed.isEmpty()) {
            return new Fired(records.fired(triggerId, eventKey) ? Outcome.ALREADY : Outcome.LAPSED, null);
        }
        QuringTriggerFire fire = claimed.get();
        long fireId = fire.getFireId();
        if (fire.getStatus() != FireStatus.STARTED) {
            return new Fired(refusal != null ? Outcome.REFUSED : Outcome.ENDED, fireId);
        }
        String message = records.message(triggerId);
        if (refreshRuns(trigger, message, fireId)) {
            records.end(List.of(fire), FireStatus.SKIPPED, REFRESH_RUNS, LocalDateTime.now(clock));
            return new Fired(Outcome.SKIPPED, fireId);
        }
        if (target != null) {
            // 대상이 있는 발화는 늘 줄을 지난다 — 비었으면 곧바로 서고, 다른 쪽이 그 대상을 다루는 중이면 다음 tick 이 잇는다.
            records.queue(fireId);
            serve(triggerId, target);
            if (ends) {
                return new Fired(Outcome.ENDED, fireId);
            }
            return new Fired(records.fire(fireId).map(f -> switch (f.getStatus()) {
                case QUEUED -> Outcome.QUEUED;
                case REFUSED -> Outcome.REFUSED;
                case FAILED -> Outcome.FAILED;
                default -> Outcome.STARTED;
            }).orElse(Outcome.REFUSED), fireId);
        }
        return new Fired(open(trigger, owner.get(), fire, message), fireId);
    }

    /** @return 주인에게 이 사건의 턴을 열어 주지 않는 까닭. 열어도 되면 null */
    private static String refusal(Optional<Account> owner, TriggerSource.TriggerEvent event) {
        if (owner.isEmpty()) {
            return "the owner's account is not usable";
        }
        // 그 턴을 연 사람이 아니면 그 순간의 역할·Universe 로 다시 잰다.
        if (event.turn() != null && !TurnAccess.mayRead(owner.get(), event.turn())) {
            return "the owner may not read that turn";
        }
        if (event.item() != null && event.item().toString().getBytes(StandardCharsets.UTF_8).length > MAX_ITEM_BYTES) {
            return "the item is larger than " + MAX_ITEM_BYTES / 1024 + " KB";
        }
        return null;
    }

    // 대상이 없는 발화 하나가 제 대화를 연다.
    private Outcome open(QuringTrigger trigger, Account owner, QuringTriggerFire fire, String message) {
        List<QuringTriggerFire> one = List.of(fire);
        LocalDateTime now = LocalDateTime.now(clock);
        String text = TriggerMessages.firstMessage(trigger.getName(), trigger.getSkill(), message,
                records.blocks(one).get(0));
        String title = fire.getSessionTitle() == null ? trigger.getName() : fire.getSessionTitle();
        try {
            TriggerTurns.Started started = turns.start(trigger.getOwnerId(), owner.name(), trigger.getUniverseId(),
                    trigger.getTriggerId(), title, text, trigger.getOrchestrator(), trigger.getModel(),
                    trigger.getEffort(), session -> records.handingOver(one, session));
            records.started(one, started.sessionId(), workflowOf(started));
            return Outcome.STARTED;
        } catch (RuntimeException e) {
            return notOpened(trigger, one, e, now);
        }
    }

    private static String workflowOf(TriggerTurns.Started started) {
        return started.workflowId() == null || started.workflowId().isEmpty() ? null : started.workflowId();
    }

    /**
     * 줄에서 뺀 발화들이 턴을 얻지 못했다 — 턴이 서지 않은 것이 확실하면 다음에 다시 열고, 다 써 버렸거나 섰을 수도 있으면 끝낸다.
     */
    private Outcome notOpened(QuringTrigger trigger, List<QuringTriggerFire> tried, RuntimeException e,
                              LocalDateTime now) {
        List<QuringTriggerFire> dequeued = records.stillOpening(tried);
        if (dequeued.isEmpty()) {
            return Outcome.QUEUED;
        }
        if (e instanceof TriggerTurns.Refused refused && refused.owners()) {
            records.end(dequeued, FireStatus.REFUSED, "the owner was refused: " + refused.code(), now);
            return Outcome.REFUSED;
        }
        String cause;
        boolean again;
        if (e instanceof TriggerTurns.Refused refused) {
            cause = refused.code() + " — " + refused.getMessage();
            again = refused.passes();
        } else {
            log.warn("[trigger] 턴을 열지 못했다: triggerId={}, 발화={}", trigger.getTriggerId(), dequeued.size(), e);
            again = e instanceof TriggerTurns.NotOpened;
            cause = OpenFailure.reason(again ? e.getCause() : e);
        }
        // 한 번의 트리거는 시각이 지나면 꺼져 다시 열 것이 없다.
        again &= trigger.getSourceKind() != TriggerSourceKind.ONCE;
        List<QuringTriggerFire> over = new ArrayList<>();
        for (QuringTriggerFire fire : dequeued) {
            if (again && fire.failuresToOpen() < RETRY_AFTER.size()) {
                // DB 의 시각 칸은 소수점 아래를 반올림하기도 한다 — 올라가면 제때의 tick 이 지나친다.
                records.retry(fire, "the conversation could not be opened and will be tried again: " + cause,
                        now.plus(RETRY_AFTER.get(fire.failuresToOpen())).truncatedTo(ChronoUnit.SECONDS));
            } else {
                over.add(fire);
            }
        }
        if (over.isEmpty()) {
            return Outcome.QUEUED;
        }
        String reason = "the conversation could not be opened" + (again ? " in " + (RETRY_AFTER.size() + 1) + " tries"
                : "") + ": " + cause;
        records.end(over, FireStatus.FAILED, reason, now);
        failed(trigger, null, reason, now);
        return Outcome.FAILED;
    }

    /** 줄 선 발화를 살핀다 — 앞 턴이 끝난 대상은 다음 턴을 연다. */
    void serveQueues() {
        takeUpLeftOpening();
        for (TriggerRecords.Queue queue : records.queues()) {
            if (!serving.getAsBoolean()) {
                return;
            }
            try {
                serve(queue.triggerId(), queue.targetKey());
            } catch (RuntimeException e) {
                log.warn("[trigger] 줄 선 발화를 열지 못했다 — 다음 tick 이 다시 본다: triggerId={}", queue.triggerId(), e);
            }
        }
        for (QuringTriggerFire due : records.retriesDue(LocalDateTime.now(clock), MAX_RETRIES_PER_TICK)) {
            if (!serving.getAsBoolean()) {
                return;
            }
            try {
                exclusive.run("trigger-fire:" + due.getFireId(), () -> openAgain(due.getFireId()));
            } catch (RuntimeException e) {
                log.warn("[trigger] 발화를 다시 열지 못했다 — 다음 tick 이 다시 본다: fireId={}", due.getFireId(), e);
            }
        }
    }

    // 연 결과를 적지 못한 채 남은 발화 — 말을 넘기지 않은 것이 확실하면 열지 못한 것과 같이 다시 열고, 아니면 끝내고 알린다.
    private void takeUpLeftOpening() {
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime before = now.minus(WAIT_FOR_OPENING);
        Set<String> seen = new HashSet<>();
        for (QuringTriggerFire left : records.leftOpening(before)) {
            String key = key(left);
            if (!seen.add(key)) {
                continue;
            }
            if (!serving.getAsBoolean()) {
                return;
            }
            try {
                exclusive.run(key, () -> takeUp(left.getTriggerId(), records.leftOpening(before).stream()
                        .filter(f -> key.equals(key(f))).toList(), now));
            } catch (RuntimeException e) {
                log.warn("[trigger] 열다 만 발화를 잇지 못했다 — 다음 tick 이 다시 본다: fireId={}", left.getFireId(), e);
            }
        }
    }

    private void takeUp(long triggerId, List<QuringTriggerFire> left, LocalDateTime now) {
        QuringTrigger trigger = records.find(triggerId).orElse(null);
        if (trigger == null) {
            return;
        }
        List<QuringTriggerFire> unsure = left.stream().filter(QuringTriggerFire::mayHaveStarted).toList();
        List<QuringTriggerFire> unopened = left.stream().filter(f -> !f.mayHaveStarted()).toList();
        if (!unsure.isEmpty()) {
            notOpened(trigger, unsure, new IllegalStateException(
                    "what became of it could not be recorded, so its turn may have started"), now);
        }
        if (!unopened.isEmpty()) {
            notOpened(trigger, unopened, new TriggerTurns.NotOpened(new IllegalStateException(
                    "it was cut off before its turn started, and why could not be recorded")), now);
        }
    }

    private static String key(QuringTriggerFire fire) {
        return fire.getTargetKey() == null ? "trigger-fire:" + fire.getFireId()
                : key(fire.getTriggerId(), fire.getTargetKey());
    }

    private static String key(long triggerId, String target) {
        return "trigger-target:" + triggerId + ":" + ItemPaths.sha256(target).substring(0, 32);
    }

    private void openAgain(long fireId) {
        LocalDateTime now = LocalDateTime.now(clock);
        // 쥐기 앞에 다른 인스턴스가 이미 열었을 수 있다.
        QuringTriggerFire fire = records.fire(fireId).filter(f -> f.getStatus() == FireStatus.QUEUED
                && f.getRetryAt() != null && !f.getRetryAt().isAfter(now)).orElse(null);
        if (fire == null) {
            return;
        }
        List<QuringTriggerFire> one = List.of(fire);
        QuringTrigger trigger = records.find(fire.getTriggerId()).filter(QuringTrigger::on).orElse(null);
        if (trigger == null) {
            records.end(one, FireStatus.REFUSED, "the trigger was switched off", now);
            return;
        }
        Optional<Account> owner = accounts.usable(trigger.getOwnerId());
        if (owner.isEmpty()) {
            records.end(one, FireStatus.REFUSED, "the owner's account is not usable", now);
            return;
        }
        String message = records.message(trigger.getTriggerId());
        if (refreshRuns(trigger, message, fireId)) {
            records.end(one, FireStatus.SKIPPED, REFRESH_RUNS, now);
            return;
        }
        records.dequeue(one, now);
        open(trigger, owner.get(), fire, message);
    }

    // 배경 갱신은 사람이 기다리지 않아 스스로 줄 서지 않는다 — 같은 앱의 앞 갱신이 돌고 있으면 두 번째를 열지 않는다(CR-C27).
    private boolean refreshRuns(QuringTrigger trigger, String message, long fireId) {
        if (!AppRefreshTriggers.SKILL.equals(trigger.getSkill())) {
            return false;
        }
        String app = AppRefreshTriggers.appOf(message);
        return app != null && refreshing(trigger.getOwnerId(), app, fireId);
    }

    // 한 대상은 한 번에 한 쪽만 다룬다 — tick 을 쥔 인스턴스와 밖의 호출을 받은 인스턴스가 함께 열면 대화가 둘이 되거나 턴이 겹친다.
    private void serve(long triggerId, String target) {
        exclusive.run(key(triggerId, target), () -> serveHeld(triggerId, target));
    }

    private void serveHeld(long triggerId, String target) {
        LocalDateTime now = LocalDateTime.now(clock);
        List<QuringTriggerFire> line = records.queued(triggerId, target, MAX_ITEMS_PER_TURN);
        if (line.isEmpty()) {
            return;
        }
        Optional<QuringTrigger> found = records.find(triggerId);
        if (found.isEmpty() || !found.get().on()) {
            records.end(line, FireStatus.REFUSED, "the trigger was switched off", now);
            return;
        }
        if (found.get().getEndPath() == null && line.stream().anyMatch(QuringTriggerFire::ends)) {
            // 기다리는 사이 주인이 끝 자리를 비웠다 — 저절로 지우는 데 대한 동의가 없다.
            records.end(line.stream().filter(QuringTriggerFire::ends).toList(), FireStatus.SKIPPED,
                    "the trigger no longer names an end path", now);
            line = line.stream().filter(f -> !f.ends()).toList();
            if (line.isEmpty()) {
                return;
            }
        }
        List<QuringTriggerFire> queued = line.stream().filter(f -> !f.ends()).toList();
        // 끝났다는 사건 뒤에 다른 사건이 왔으면 대상은 끝난 것이 아니다 — 다시 끝나면 출처가 다시 알린다.
        List<QuringTriggerFire> overtaken = queued.isEmpty() ? List.of()
                : line.subList(0, line.indexOf(queued.get(queued.size() - 1))).stream().filter(QuringTriggerFire::ends)
                        .toList();
        if (!overtaken.isEmpty()) {
            records.end(overtaken, FireStatus.SKIPPED, "another event of the same target came after it", now);
        }
        QuringTrigger trigger = found.get();
        String owner = trigger.getOwnerId();
        String session = records.target(triggerId, target);
        TriggerTurns.Reach reach = session == null ? TriggerTurns.Reach.GONE : turns.reach(session, owner);
        // 지운 대화의 턴은 아직 돌아도 새 대화를 막지 않는다.
        if (reach == TriggerTurns.Reach.RUNNING
                || reach == TriggerTurns.Reach.IDLE && startedJustNow(triggerId, target, session, now)) {
            return;
        }
        // 앞의 사건이 열다 만 채 남았다 — 다시 줄에 설 때까지 뒤의 사건이 앞지르지 않는다.
        if (records.running(triggerId, target).stream().anyMatch(f -> f.getWorkflowId() == null && !f.mayHaveStarted())) {
            return;
        }
        if (queued.isEmpty()) {
            end(line, reach == TriggerTurns.Reach.GONE ? null : session, owner, now);
            return;
        }
        Optional<Account> account = accounts.usable(owner);
        if (account.isEmpty()) {
            records.end(queued, FireStatus.REFUSED, "the owner's account is not usable", now);
            return;
        }
        // 다시 열 때를 기다리는 사건이 있으면 줄 전체가 기다린다 — 뒤의 사건이 앞지르지 않는다.
        if (queued.stream().anyMatch(f -> f.getRetryAt() != null && f.getRetryAt().isAfter(now))) {
            return;
        }
        String text = TriggerMessages.firstMessage(trigger.getName(), trigger.getSkill(), records.message(triggerId),
                String.join("\n\n", records.blocks(queued)));
        // 여럿을 함께 실으면 나중 사건의 제목이 지금의 것이다.
        String title = queued.stream().map(QuringTriggerFire::getSessionTitle).filter(Objects::nonNull)
                .reduce((earlier, later) -> later).orElse(null);
        boolean continues = reach == TriggerTurns.Reach.IDLE;
        records.dequeue(queued, now);
        Consumer<String> handingOver = opening -> records.handingOver(queued, opening);
        try {
            TriggerTurns.Started started = continues
                    ? turns.next(session, owner, triggerId, trigger.getName(), title, text, handingOver)
                    : turns.start(owner, account.get().name(), trigger.getUniverseId(), triggerId,
                            title == null ? trigger.getName() : title, text, trigger.getOrchestrator(),
                            trigger.getModel(), trigger.getEffort(), handingOver);
            records.started(queued, started.sessionId(), workflowOf(started));
            records.target(triggerId, target, started.sessionId(), now);
        } catch (RuntimeException e) {
            if (e instanceof TriggerTurns.Refused refused && "session.busy".equals(refused.code())) {
                records.requeue(queued);
                return;
            }
            notOpened(trigger, queued, e, now);
        }
    }

    // 기다려야 하면 줄에 둔다 — 다음 tick 이 다시 본다. 기다림에 상한은 없다: 사람의 답을 기다리는 턴은 며칠도 간다.
    private void end(List<QuringTriggerFire> ends, String session, String owner, LocalDateTime now) {
        String done = switch (session == null ? TriggerTurns.End.GONE : turns.end(session, owner)) {
            case DELETED -> "the conversation of its target was deleted";
            case GONE -> "its target has no conversation";
            case SHARED -> "other people are in the conversation of its target, so it stays";
            case WAITS -> null;
        };
        if (done != null) {
            records.end(ends, FireStatus.DONE, done, now);
        }
    }

    // 다른 인스턴스가 방금 연 턴은 저장소의 대화 상태에 아직 없을 수 있다.
    private boolean startedJustNow(long triggerId, String target, String session, LocalDateTime now) {
        for (QuringTriggerFire f : records.running(triggerId, target)) {
            if (session.equals(f.getSessionId()) && f.getWorkflowId() != null
                    && finished.ending(f.getWorkflowId()).isEmpty()
                    && f.turnSince().plus(NOT_YET_RECORDED).isAfter(now)) {
                return true;
            }
        }
        return false;
    }

    // 줄의 차례 — 한 인스턴스 안에서는 늘 커지고, 인스턴스 사이에서는 시각이 가른다.
    private long nextQueueNo() {
        long now = clock.millis() * 1000;
        return queueNo.updateAndGet(last -> Math.max(last + 1, now));
    }

    // 그 주인의 App Refresh 트리거 가운데 이 앱을 가리키는 것의 발화가 아직 끝나지 않았다 — 손으로 만든 두 번째 트리거도 같은 앱이면 센다.
    private boolean refreshing(String owner, String app, long fireId) {
        for (QuringTriggerFire open : records.waiting()) {
            if (open.getFireId() == fireId) {
                continue;
            }
            Optional<QuringTrigger> other = records.find(open.getTriggerId());
            if (other.isPresent() && owner.equals(other.get().getOwnerId())
                    && AppRefreshTriggers.SKILL.equals(other.get().getSkill())
                    && app.equals(AppRefreshTriggers.appOf(records.message(open.getTriggerId())))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 턴을 연 발화의 끝을 적는다 — 끝난 턴은 DONE·FAILED, 기다림의 상한을 넘긴 것은 UNKNOWN. 서버가 멈춰 끊긴 턴은 실패가 아니다: 이어
     * 선 턴의 끝이 이 발화의 끝이고, 이어지지 않으면 UNKNOWN 이다.
     */
    void settle() {
        LocalDateTime now = LocalDateTime.now(clock);
        // 여러 발화를 실은 턴 하나의 실패는 실패 하나다.
        Set<String> counted = new HashSet<>();
        for (QuringTriggerFire fire : records.waiting()) {
            try {
                settle(fire, now, counted);
            } catch (RuntimeException e) {
                log.warn("[trigger] 발화의 끝을 적지 못했다 — 다음 tick 이 다시 본다: fireId={}: {}", fire.getFireId(),
                        e.toString());
            }
        }
    }

    private void settle(QuringTriggerFire fire, LocalDateTime now, Set<String> counted) {
        Optional<FinishedTurns.Ending> ending = fire.getWorkflowId() == null ? Optional.empty()
                : finished.ending(fire.getWorkflowId());
        if (ending.isPresent() && ending.get().endedAt() != null) {
            String status = ending.get().status();
            if (ending.get().cutOff()) {
                settleCutOff(fire, now);
            } else if ("completed".equals(status)) {
                records.end(fire.getFireId(), FireStatus.DONE, null, now);
                records.succeeded(fire.getTriggerId());
            } else if ("interrupted".equals(status)) {
                // 사람이 멈춘 턴은 트리거가 고장 났다는 말도, 잘 돈다는 말도 아니다 — 실패의 수를 그대로 둔다.
                records.end(fire.getFireId(), FireStatus.DONE, "the turn was stopped before its end", now);
            } else {
                records.end(fire.getFireId(), FireStatus.FAILED, "the turn ended " + status, now);
                if (counted.add(fire.getWorkflowId())) {
                    records.find(fire.getTriggerId()).ifPresent(t -> failed(t, fire.getSessionId(), "the turn ended "
                            + status, now));
                }
            }
            return;
        }
        // 열다 만 발화에는 끝을 알릴 턴이 없다 — takeUpLeftOpening 이 잇는다.
        if (fire.turnSince().plus(WAIT_FOR_END).isBefore(now) && !records.opening(fire)) {
            records.end(fire.getFireId(), FireStatus.UNKNOWN, "the turn did not report an end within "
                    + WAIT_FOR_END.toHours() + " hours", now);
        }
    }

    private void settleCutOff(QuringTriggerFire fire, LocalDateTime now) {
        // 이어 갈 것인가를 먼저 본다 — 이어 선 턴을 먼저 찾으면 두 읽기 사이에 선 턴을 놓친다.
        if (turns.awaitsContinuation(fire.getSessionId())) {
            return;
        }
        Optional<String> next = finished.continuationOf(fire.getWorkflowId());
        if (next.isPresent()) {
            records.continued(fire.getFireId(), next.get(), now);
        } else {
            records.end(fire.getFireId(), FireStatus.UNKNOWN,
                    "the server stopped while the turn ran, and the turn was not continued", now);
        }
    }

    /** 출처를 읽지 못했다 — 실패한 발화와 같이 세고 알린다. */
    void readFailed(QuringTrigger trigger, TriggerSource.Polled polled) {
        LocalDateTime now = LocalDateTime.now(clock);
        after(trigger, null, polled.failure(), records.readFailed(trigger, TriggerService.FAILURE_LIMIT,
                polled.failure(), now, polled.nextFireAt()));
    }

    private void failed(QuringTrigger trigger, String sessionId, String reason, LocalDateTime now) {
        after(trigger, sessionId, reason, records.failed(trigger.getTriggerId(), TriggerService.FAILURE_LIMIT, reason,
                now));
    }

    private void after(QuringTrigger trigger, String sessionId, String reason, TriggerRecords.Failure failure) {
        if (failure == TriggerRecords.Failure.SWITCHED_OFF) {
            log.warn("[trigger] 잇따른 실패로 트리거를 껐다: triggerId={}: {}", trigger.getTriggerId(), reason);
            tell(Entry.SystemMessage.TRIGGER_OFF, trigger, sessionId, reason);
        } else if (failure == TriggerRecords.Failure.FIRST) {
            tell(Entry.SystemMessage.TRIGGER_FAILED, trigger, sessionId, reason);
        }
    }

    // 남기지 못해도 발화는 그대로다 — 까닭은 트리거의 목록에도 있다.
    private void tell(String code, QuringTrigger trigger, String sessionId, String reason) {
        try {
            notices.tell(code, trigger, sessionId, TriggerRecords.cut(reason, 1000));
        } catch (RuntimeException e) {
            log.warn("[trigger] 주인에게 전하지 못했다: triggerId={}, code={}: {}", trigger.getTriggerId(), code,
                    e.toString());
        }
    }
}
