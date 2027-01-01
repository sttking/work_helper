package com.daquv.quviagent.trigger;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.daquv.quviagent.store.FinishedTurns;
import com.daquv.quviagent.store.FinishedTurns.PersonTurn;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 끝난 사람의 턴 — 끝나고 물러나지 않은, 목록에 서는 대화의 맨 위 턴 가운데 트리거가 열지 않은 것. 읽은 자리 뒤에 끝난 것을 tick 마다
 * 끝난 차례대로 한 번 읽는다. 켜기 전·끈 동안 끝난 턴은 읽지 않는다.
 */
final class TurnEndedSource implements TriggerSource {

    static final Set<String> COMPLETED = Set.of("completed");
    // 끝난 때를 적는 트랜잭션이 끝나기 전에 그 뒤의 자리로 넘어가지 않게 — 늦게 보이는 줄을 건너뛰지 않는 여유다.
    static final Duration SETTLE = Duration.ofSeconds(10);

    private final FinishedTurns finished;

    TurnEndedSource(FinishedTurns finished) {
        this.finished = finished;
    }

    @Override
    public TriggerSourceKind kind() {
        return TriggerSourceKind.TURN_ENDED;
    }

    @Override
    public void arm(QuringTrigger trigger, LocalDateTime now) {
        trigger.setCursorAt(now);
    }

    @Override
    public Polled poll(QuringTrigger trigger, LocalDateTime now, int budget) {
        LocalDateTime after = trigger.getCursorAt();
        if (after == null) {
            return new Polled(List.of(), now, null);
        }
        LocalDateTime upTo = now.minus(SETTLE);
        if (!upTo.isAfter(after) || budget <= 0) {
            return Polled.NOTHING;
        }
        List<PersonTurn> found = turns(trigger, after, upTo, budget + 1);
        List<PersonTurn> taken = found.size() > budget ? found.subList(0, budget) : found;
        List<TriggerEvent> events = new ArrayList<>();
        for (PersonTurn turn : taken) {
            events.add(new TriggerEvent("turn:" + turn.workflowId(), item(turn), block(turn), turn));
        }
        if (found.size() <= budget) {
            return new Polled(events, upTo, null);
        }
        // 예산에서 잘렸다 — 다음 tick 이 남은 것부터 읽게 남은 첫 턴과 같은 때에 끝난 턴 앞에 선다. 그 앞이 없으면 자리를 두고, 이미
        // 발화한 턴은 발화 표가 거른다.
        LocalDateTime firstLeft = found.get(budget).endedAt();
        LocalDateTime cursor = null;
        for (PersonTurn turn : taken) {
            if (turn.endedAt().isBefore(firstLeft)) {
                cursor = turn.endedAt();
            }
        }
        return new Polled(events, cursor, null);
    }

    private List<PersonTurn> turns(QuringTrigger trigger, LocalDateTime after, LocalDateTime upTo, int limit) {
        if (trigger.getTurnScope() == TurnScope.UNIVERSE) {
            return trigger.getUniverseId() == null ? List.of()
                    : finished.personTurnsInUniverse(trigger.getUniverseId(), COMPLETED, after, upTo, limit);
        }
        return finished.personTurnsOf(trigger.getOwnerId(), COMPLETED, after, upTo, limit);
    }

    private static JsonNode item(PersonTurn turn) {
        return TriggerSource.item("workflowId", turn.workflowId()).put("sessionId", turn.sessionId())
                .put("person", turn.userId()).put("endedAt", endedAt(turn));
    }

    private static String endedAt(PersonTurn turn) {
        return turn.endedAt().atOffset(ZoneOffset.UTC).atZoneSameInstant(TriggerSchedules.ZONE).toOffsetDateTime()
                .toString();
    }

    private static String block(PersonTurn turn) {
        return "Event: a person's turn ended.\n"
                + "- workflowId: " + turn.workflowId() + "\n"
                + "- sessionId: " + turn.sessionId() + "\n"
                + "- person: " + turn.userId() + "\n"
                + "- endedAt: " + endedAt(turn) + "\n"
                + "Read that turn with ReadTurns (workflowId " + turn.workflowId() + ").";
    }
}
