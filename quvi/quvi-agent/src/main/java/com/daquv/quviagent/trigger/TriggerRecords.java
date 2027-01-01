package com.daquv.quviagent.trigger;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.store.LongTexts;
import com.daquv.quviagent.support.Ids;

/** 트리거와 발화의 줄, 첫 말의 긴 글 — 쓰기마다 제 트랜잭션이다. */
final class TriggerRecords {

    private final QuringTriggerRepository triggers;
    private final QuringTriggerFireRepository fires;
    private final QuringTriggerMoveRepository moves;
    private final QuringTriggerTargetRepository targets;
    private final LongTexts texts;
    private final TransactionTemplate tx;

    TriggerRecords(QuringTriggerRepository triggers, QuringTriggerFireRepository fires,
                   QuringTriggerMoveRepository moves, QuringTriggerTargetRepository targets, LongTexts texts,
                   PlatformTransactionManager transactions) {
        this.triggers = triggers;
        this.fires = fires;
        this.moves = moves;
        this.targets = targets;
        this.texts = texts;
        this.tx = new TransactionTemplate(transactions);
    }

    Optional<QuringTrigger> find(long triggerId) {
        return tx.execute(s -> triggers.findById(triggerId));
    }

    /** 옮긴 트리거를 옛 id 로 찾는다. */
    Optional<QuringTrigger> findLegacy(String legacyId) {
        return tx.execute(s -> triggers.findByLegacyId(legacyId));
    }

    /** 그 사람의 트리거 — 남의 id 는 없는 트리거와 같다. */
    Optional<QuringTrigger> owned(long triggerId, String owner) {
        return tx.execute(s -> triggers.findByTriggerIdAndOwnerId(triggerId, owner));
    }

    List<QuringTrigger> ownedBy(String owner) {
        return tx.execute(s -> triggers.findByOwnerIdOrderByCreatedAtAscTriggerIdAsc(owner));
    }

    long countOwnedBy(String owner) {
        Long count = tx.execute(s -> triggers.countByOwnerId(owner));
        return count == null ? 0 : count;
    }

    List<QuringTrigger> polled() {
        List<QuringTrigger> on = tx.execute(s -> triggers.findByEnabledAndSourceKindInOrderByTriggerIdAsc(true,
                List.of(TriggerSourceKind.SCHEDULE, TriggerSourceKind.TURN_ENDED, TriggerSourceKind.ONCE,
                        TriggerSourceKind.MCP)));
        return on == null ? List.of() : on.stream().filter(QuringTrigger::known).toList();
    }

    /** @param message 빈 글이면 첫 말을 지운다 */
    QuringTrigger save(QuringTrigger trigger, String message) {
        return tx.execute(s -> {
            QuringTrigger saved = triggers.saveAndFlush(trigger);
            String id = String.valueOf(saved.getTriggerId());
            if (message == null || message.isBlank()) {
                texts.delete(QuringTrigger.TEXT_ENTITY, id);
            } else {
                texts.write(QuringTrigger.TEXT_ENTITY, id, QuringTrigger.TEXT_MESSAGE, message);
            }
            return saved;
        });
    }

    QuringTrigger save(QuringTrigger trigger) {
        return tx.execute(s -> triggers.saveAndFlush(trigger));
    }

    // 앱이 자식을 지운다 — DB 의 FK 에 기대지 않는다.
    void delete(QuringTrigger trigger) {
        tx.executeWithoutResult(s -> {
            queued(trigger.getTriggerId()).forEach(this::forgetBlock);
            fires.deleteOf(trigger.getTriggerId());
            targets.deleteOf(trigger.getTriggerId());
            texts.delete(QuringTrigger.TEXT_ENTITY, String.valueOf(trigger.getTriggerId()));
            triggers.findById(trigger.getTriggerId()).ifPresent(triggers::delete);
        });
    }

    /** @return 첫 말. 없으면 빈 글 */
    String message(long triggerId) {
        String text = tx.execute(s -> texts.read(QuringTrigger.TEXT_ENTITY, String.valueOf(triggerId),
                QuringTrigger.TEXT_MESSAGE));
        return text == null ? "" : text;
    }

    Map<Long, String> messages(Collection<Long> triggerIds) {
        Map<String, String> read = tx.execute(s -> texts.readMany(QuringTrigger.TEXT_ENTITY,
                triggerIds.stream().map(String::valueOf).toList(), QuringTrigger.TEXT_MESSAGE));
        Map<Long, String> out = new LinkedHashMap<>();
        if (read != null) {
            read.forEach((id, text) -> out.put(Long.valueOf(id), text));
        }
        return out;
    }

    /** 그 사람의 옛 Conversation Trigger 를 옮긴 결과 — 옮기지 않은 것도 든다. */
    List<QuringTriggerMove> movesOf(String owner) {
        return tx.execute(s -> moves.findByOwnerIdOrderByMovedAtAscMoveIdAsc(owner));
    }

    boolean moved(String legacyId) {
        return Boolean.TRUE.equals(tx.execute(s -> moves.existsByLegacyId(legacyId)));
    }

    void addMove(QuringTriggerMove move) {
        tx.executeWithoutResult(s -> moves.saveAndFlush(move));
    }

    /** 한 트랜잭션 — 안의 쓰기(이 클래스의 다른 쓰기 포함)가 함께 서거나 함께 물러진다. */
    void inOneTransaction(Runnable work) {
        tx.executeWithoutResult(s -> work.run());
    }

    /** 옮겨 온 마지막 실행 같은, 이미 끝난 발화 줄을 그대로 넣는다. */
    void addFire(QuringTriggerFire fire) {
        tx.executeWithoutResult(s -> fires.saveAndFlush(fire));
    }

    // ===== 발화 =====

    boolean fired(long triggerId, String eventKey) {
        return Boolean.TRUE.equals(tx.execute(s -> fires.existsByTriggerIdAndEventKey(triggerId, eventKey)));
    }

    /**
     * 사건 하나의 발화 줄을 먼저 넣는다 — 같은 사건의 줄이 이미 있거나(다른 인스턴스가 먼저 넣었거나), 읽은 뒤에 주인이 트리거를 껐거나
     * 한 번의 시각을 옮겼으면 빈 값이다. 여는 데 드는 것이 줄과 함께 서므로, 그 뒤에 끊겨도 이 줄로 다시 열 수 있다.
     *
     * @param read  사건을 읽을 때의 트리거
     * @param fire  넣을 줄 — {@link FireStatus#STARTED}(턴은 아직 없다)거나 이미 끝난 것
     * @param block 턴이 설 때 실을 사건의 글. 이미 끝난 줄이면 남기지 않는다
     */
    Optional<QuringTriggerFire> claim(QuringTrigger read, QuringTriggerFire fire, String block) {
        try {
            return tx.execute(s -> triggers.lock(read.getTriggerId()).filter(t -> t.on() && sameOnce(t, read)).map(t -> {
                QuringTriggerFire saved = fires.saveAndFlush(fire);
                if (fire.getStatus() == FireStatus.STARTED) {
                    texts.write(QuringTriggerFire.TEXT_ENTITY, String.valueOf(fire.getFireId()),
                            QuringTriggerFire.TEXT_BLOCK, block);
                }
                return saved;
            }));
        } catch (DataIntegrityViolationException taken) {
            return Optional.empty();
        }
    }

    private static boolean sameOnce(QuringTrigger now, QuringTrigger read) {
        return read.getSourceKind() != TriggerSourceKind.ONCE
                || Objects.equals(now.getNextFireAt(), read.getNextFireAt());
    }

    void started(long fireId, String sessionId, String workflowId) {
        tx.executeWithoutResult(s -> fires.findById(fireId).ifPresent(f -> {
            f.setSessionId(sessionId);
            f.setWorkflowId(workflowId);
            fires.save(f);
        }));
    }

    /** 끊긴 턴을 이은 턴을 이 발화의 턴으로 삼는다 — 끝을 기다리는 시간도 여기서 다시 센다. */
    void continued(long fireId, String workflowId, LocalDateTime now) {
        tx.executeWithoutResult(s -> fires.findById(fireId).ifPresent(f -> {
            f.setWorkflowId(workflowId);
            f.setStartedAt(now);
            fires.save(f);
        }));
    }

    void end(long fireId, FireStatus status, String reason, LocalDateTime now) {
        tx.executeWithoutResult(s -> fires.findById(fireId).ifPresent(f -> {
            f.setStatus(status);
            f.setReason(cut(reason, 1000));
            f.setEndedAt(now);
            f.setRetryAt(null);
            fires.save(f);
        }));
    }

    // ===== 대상 대화와 줄 =====

    /** 넣어 둔 발화를 그 대상의 줄에 세운다. */
    void queue(long fireId) {
        tx.executeWithoutResult(s -> fires.findById(fireId).ifPresent(f -> {
            f.setStatus(FireStatus.QUEUED);
            fires.save(f);
        }));
    }

    /** 줄에 선 것이 있는 (트리거, 대상) — 오래 기다린 것부터. */
    List<Queue> queues() {
        List<Object[]> rows = tx.execute(s -> fires.queues(FireStatus.QUEUED));
        return rows == null ? List.of() : rows.stream().map(r -> new Queue((Long) r[0], (String) r[1])).toList();
    }

    /** 대상이 없는 발화 가운데 다시 열 때가 된 것 — 저마다 제 대화를 연다. */
    List<QuringTriggerFire> retriesDue(LocalDateTime now, int limit) {
        return tx.execute(s -> fires.findByStatusAndTargetKeyIsNullAndRetryAtLessThanEqualOrderByQueueNoAsc(
                FireStatus.QUEUED, now, PageRequest.of(0, limit)));
    }

    record Queue(long triggerId, String targetKey) {
    }

    List<QuringTriggerFire> queued(long triggerId, String targetKey, int limit) {
        return tx.execute(s -> fires.queued(triggerId, targetKey, FireStatus.QUEUED, PageRequest.of(0, limit)));
    }

    private List<QuringTriggerFire> queued(long triggerId) {
        return fires.findByTriggerIdAndStatus(triggerId, FireStatus.QUEUED);
    }

    /** 그 대상의 발화 가운데 연 턴이 끝을 알리지 않은 것. */
    List<QuringTriggerFire> running(long triggerId, String targetKey) {
        return tx.execute(s -> fires.findByTriggerIdAndTargetKeyAndStatus(triggerId, targetKey, FireStatus.STARTED));
    }

    /** 줄 선 발화들의 사건의 글 — 준 차례대로. */
    List<String> blocks(List<QuringTriggerFire> queued) {
        List<String> ids = queued.stream().map(f -> String.valueOf(f.getFireId())).toList();
        Map<String, String> read = tx.execute(s -> texts.readMany(QuringTriggerFire.TEXT_ENTITY, ids,
                QuringTriggerFire.TEXT_BLOCK));
        return ids.stream().map(id -> read == null ? "" : read.getOrDefault(id, "")).toList();
    }

    /** 턴을 열기 앞에 줄에서 뺀다. */
    void dequeue(List<QuringTriggerFire> queued, LocalDateTime now) {
        tx.executeWithoutResult(s -> queued.forEach(each -> fires.findById(each.getFireId()).ifPresent(f -> {
            f.setStatus(FireStatus.STARTED);
            f.setStartedAt(now);
            f.setRetryAt(null);
            f.setOpenFailures(f.failuresToOpen());
            fires.save(f);
        })));
    }

    /**
     * 말을 넘기기 바로 앞에 그 대화를 적는다 — 이 뒤에 끊긴 발화는 턴이 섰을 수도 있다. 받은 발화들에도 적는다.
     *
     * @throws IllegalStateException 여는 사이 다른 쪽이 그 발화를 넘겨받았다. 말을 넘기면 안 된다
     */
    void handingOver(List<QuringTriggerFire> dequeued, String sessionId) {
        tx.executeWithoutResult(s -> dequeued.forEach(each -> {
            QuringTriggerFire f = fires.lock(each.getFireId()).filter(now -> sameTry(now, each))
                    .orElseThrow(() -> new IllegalStateException("the event was taken over while its conversation opened"));
            f.setSessionId(sessionId);
            fires.save(f);
        }));
        dequeued.forEach(f -> f.setSessionId(sessionId));
    }

    /** 그 가운데 아직 이 시도의 것 — 오래 걸린 사이 다른 쪽이 넘겨받은 것은 빠진다. */
    List<QuringTriggerFire> stillOpening(List<QuringTriggerFire> dequeued) {
        return tx.execute(s -> dequeued.stream()
                .filter(each -> fires.findById(each.getFireId()).filter(f -> sameTry(f, each)).isPresent()).toList());
    }

    private static boolean sameTry(QuringTriggerFire now, QuringTriggerFire read) {
        return now.getStatus() == FireStatus.STARTED && now.getWorkflowId() == null
                && now.failuresToOpen() == read.failuresToOpen()
                && Objects.equals(now.getSessionId(), read.getSessionId());
    }

    /** {@code before} 보다 먼저 열기 시작했는데 어떻게 됐는지 적히지 않은 발화 — 적는 것이 실패했거나 여는 사이 서버가 멈췄다. */
    List<QuringTriggerFire> leftOpening(LocalDateTime before) {
        return waiting().stream().filter(f -> f.turnSince().isBefore(before) && opening(f)).toList();
    }

    /** 아직 열기의 결과가 적히지 않았는가 — 사건의 글은 결과를 적을 때 지운다. 곧바로 끝난 턴은 workflow 없이도 결과가 적힌 것이다. */
    boolean opening(QuringTriggerFire fire) {
        return fire.getWorkflowId() == null && !blocks(List.of(fire)).get(0).isEmpty();
    }

    /** 열려던 대화에서 그 사이 턴이 돌기 시작했다 — 있던 자리로 돌려놓는다. */
    void requeue(List<QuringTriggerFire> dequeued) {
        tx.executeWithoutResult(s -> dequeued.forEach(each -> backInLine(each, f -> f.setRetryAt(null))));
    }

    /** 턴이 서지 않은 채 실패했다 — 줄의 제자리로 돌려놓고 {@code retryAt} 에 다시 연다. */
    void retry(QuringTriggerFire dequeued, String reason, LocalDateTime retryAt) {
        tx.executeWithoutResult(s -> backInLine(dequeued, f -> {
            f.setOpenFailures(f.failuresToOpen() + 1);
            f.setRetryAt(retryAt);
            f.setReason(cut(reason, 1000));
        }));
    }

    // 잠그고 본다 — 보고 쓰는 사이에 여는 쪽이 말을 넘기면 두 번 돈다.
    private void backInLine(QuringTriggerFire dequeued, Consumer<QuringTriggerFire> change) {
        fires.lock(dequeued.getFireId()).filter(f -> sameTry(f, dequeued)).ifPresent(f -> {
            f.setStatus(FireStatus.QUEUED);
            f.setStartedAt(null);
            f.setSessionId(null);
            change.accept(f);
            fires.save(f);
        });
    }

    /** 턴 하나가 실어 간 발화들. */
    void started(List<QuringTriggerFire> carried, String sessionId, String workflowId) {
        tx.executeWithoutResult(s -> carried.forEach(each -> fires.findById(each.getFireId()).ifPresent(f -> {
            f.setSessionId(sessionId);
            f.setWorkflowId(workflowId);
            // 앞서 열지 못한 까닭은 이제 이 발화의 것이 아니다.
            f.setReason(null);
            fires.save(f);
            forgetBlock(f);
        })));
    }

    void end(List<QuringTriggerFire> all, FireStatus status, String reason, LocalDateTime now) {
        tx.executeWithoutResult(s -> all.forEach(each -> fires.findById(each.getFireId()).ifPresent(f -> {
            f.setStatus(status);
            f.setReason(cut(reason, 1000));
            f.setEndedAt(now);
            f.setRetryAt(null);
            fires.save(f);
            forgetBlock(f);
        })));
    }

    /** 꺼진 트리거의 줄은 서지 않는다 — 다시 켜도 꺼지기 전의 사건은 돌아오지 않는다. */
    void refuseQueued(long triggerId, String reason, LocalDateTime now) {
        tx.executeWithoutResult(s -> end(queued(triggerId), FireStatus.REFUSED, reason, now));
    }

    private void forgetBlock(QuringTriggerFire fire) {
        texts.delete(QuringTriggerFire.TEXT_ENTITY, String.valueOf(fire.getFireId()));
    }

    /** @return 그 대상의 대화. 아직 없으면 null */
    String target(long triggerId, String targetKey) {
        return tx.execute(s -> targets.findByTriggerIdAndTargetKey(triggerId, targetKey)
                .map(QuringTriggerTarget::getSessionId).orElse(null));
    }

    void target(long triggerId, String targetKey, String sessionId, LocalDateTime now) {
        tx.executeWithoutResult(s -> {
            QuringTriggerTarget target = targets.findByTriggerIdAndTargetKey(triggerId, targetKey)
                    .orElseGet(() -> QuringTriggerTarget.builder().targetId(Ids.newLong()).triggerId(triggerId)
                            .targetKey(targetKey).createdAt(now).build());
            target.setSessionId(sessionId);
            target.setUpdatedAt(now);
            targets.save(target);
        });
    }

    List<QuringTriggerTarget> targets(long triggerId, int limit) {
        return tx.execute(s -> targets.latest(triggerId, PageRequest.of(0, limit)));
    }

    Optional<QuringTriggerFire> fire(long triggerId, String eventKey) {
        return tx.execute(s -> fires.findByTriggerIdAndEventKey(triggerId, eventKey));
    }

    Optional<QuringTriggerFire> fire(long fireId) {
        return tx.execute(s -> fires.findById(fireId));
    }

    List<QuringTriggerFire> waiting() {
        return tx.execute(s -> fires.findByStatus(FireStatus.STARTED));
    }

    List<QuringTriggerFire> latest(long triggerId, int limit) {
        return tx.execute(s -> fires.latest(triggerId, PageRequest.of(0, limit)));
    }

    long firesSince(long triggerId, LocalDateTime since) {
        Long count = tx.execute(s -> fires.countSince(triggerId, since));
        return count == null ? 0 : count;
    }

    // ===== 엔진이 옮기는 칸 =====

    /**
     * 밖을 읽은 출처면 커서와 읽은 때도 적는다 — 읽는 사이 주인이 출처의 설정을 바꿨거나 다시 켰으면 아무것도 적지 않는다: 그때 새로 둔
     * 자리를 옛 설정의 커서가 덮으면 새 item 이 끝내 사건이 되지 않는다.
     *
     * @param read   읽을 때의 트리거
     * @param cursor MCP 의 읽기에서 다룬 자리까지의 커서. 그대로면 null
     */
    void advance(QuringTrigger read, TriggerSource.Polled polled, String cursor, LocalDateTime now) {
        long triggerId = read.getTriggerId();
        if (!polled.read()) {
            advance(triggerId, polled);
            return;
        }
        tx.executeWithoutResult(s -> {
            if (!asRead(read)) {
                return;
            }
            if (cursor != null) {
                triggers.moveCursorValue(triggerId, cursor);
            }
            triggers.readDone(triggerId, now, polled.nextFireAt());
        });
    }

    // 줄을 잠그고 본다 — 보고 쓰는 사이에 주인의 저장이 끼지 못한다.
    private boolean asRead(QuringTrigger read) {
        return triggers.lock(read.getTriggerId()).filter(t -> Objects.equals(t.mcp(), read.mcp())
                && Objects.equals(t.getEnabledAt(), read.getEnabledAt())).isPresent();
    }

    void advance(long triggerId, TriggerSource.Polled polled) {
        if (polled.cursorAt() == null && polled.nextFireAt() == null) {
            return;
        }
        tx.executeWithoutResult(s -> {
            if (polled.cursorAt() != null) {
                triggers.moveCursor(triggerId, polled.cursorAt());
            }
            if (polled.nextFireAt() != null) {
                triggers.moveNextFire(triggerId, polled.nextFireAt());
            }
        });
    }

    /** 실패 하나가 트리거에 한 일. */
    enum Failure {
        /** 잇따른 실패의 첫 번째다. */
        FIRST, COUNTED, SWITCHED_OFF,
        /** 읽는 사이 주인이 설정을 바꿨다 — 옛 설정의 실패라 적지 않는다. */
        NOT_COUNTED
    }

    Failure failed(long triggerId, int limit, String reason, LocalDateTime now) {
        return tx.execute(s -> {
            triggers.countFailure(triggerId);
            return after(triggerId, limit, reason, now, false);
        });
    }

    /** @param read 읽을 때의 트리거 */
    Failure readFailed(QuringTrigger read, int limit, String reason, LocalDateTime now, LocalDateTime next) {
        long triggerId = read.getTriggerId();
        return tx.execute(s -> {
            if (!asRead(read)) {
                return Failure.NOT_COUNTED;
            }
            // 읽기 실패를 적으면 last_read_at 이 덮인다 — 그 앞에 본다.
            boolean afterGoodRead = lastWasGoodRead(triggerId);
            triggers.readFailed(triggerId, cut(reason, 1000), now, next);
            return after(triggerId, limit, reason, now, afterGoodRead);
        });
    }

    // 된 읽기는 실패한 발화의 수를 지우지 않는다 — 합한 수로는 바로 앞이 된 읽기였는지 알 수 없다. 읽은 때와 같은 때에 끝난 발화는 그
    // 읽기가 연 것이라 읽기보다 뒤다.
    private boolean lastWasGoodRead(long triggerId) {
        return triggers.findById(triggerId).filter(t -> t.getLastReadAt() != null
                && (t.getReadFailureCount() == null || t.getReadFailureCount() == 0)
                && !fires.existsByTriggerIdAndStatusAndEndedAtGreaterThanEqual(triggerId, FireStatus.FAILED,
                        t.getLastReadAt())).isPresent();
    }

    /** @param afterGoodRead 바로 앞이 된 읽기였다 — 앞서 실패한 발화가 남아 있어도 첫 실패다 */
    private Failure after(long triggerId, int limit, String reason, LocalDateTime now, boolean afterGoodRead) {
        if (triggers.switchOffAfter(triggerId, limit, cut("switched off after " + limit
                + " failures in a row; the last: " + reason, 1000), now, true, false) == 1) {
            end(queued(triggerId), FireStatus.REFUSED, "the trigger was switched off", now);
            return Failure.SWITCHED_OFF;
        }
        // 켜져 있는지는 보지 않는다 — ONCE 는 턴이 끝나기 전에 스스로 꺼지고, 주인이 끈 뒤에 끝나는 턴도 있다.
        return afterGoodRead || triggers.findById(triggerId).map(t -> t.failures() == 1).orElse(false)
                ? Failure.FIRST : Failure.COUNTED;
    }

    /**
     * 한 번의 시각이 지나 스스로 끈다 — 이미 꺼져 있거나, 턴을 여는 사이 주인이 새 시각을 줬으면 그대로다.
     *
     * @param read 사건을 읽을 때의 트리거
     */
    void switchOff(QuringTrigger read, String reason, LocalDateTime now) {
        tx.executeWithoutResult(s -> triggers.lock(read.getTriggerId()).filter(t -> sameOnce(t, read))
                .ifPresent(t -> triggers.switchOff(t.getTriggerId(), cut(reason, 1000), now, true, false)));
    }

    void succeeded(long triggerId) {
        tx.executeWithoutResult(s -> triggers.clearFailures(triggerId));
    }

    static String cut(String text, int max) {
        if (text == null || text.length() <= max) {
            return text;
        }
        return text.substring(0, max - 1) + "…";
    }
}
