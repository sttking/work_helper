package com.daquv.quviagent.trigger;

import java.time.LocalDateTime;
import java.util.List;

import com.daquv.quviagent.store.FinishedTurns.PersonTurn;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 트리거를 일으키는 사건의 출처 하나 — 종류({@link TriggerSourceKind})마다 하나. 시각은 모두 UTC 벽시계다.
 *
 * <p>불변식: 켜기 전·끈 동안의 사건은 발화하지 않는다 — 만들거나 켤 때 {@link #arm} 이 자리를 지금에 둔다.
 */
interface TriggerSource {

    TriggerSourceKind kind();

    /**
     * 확인을 묻기 전에 이 설정으로 사건을 읽을 수 있는지 본다.
     *
     * @param candidate 저장하지 않은 줄 — 주인·Universe 와 출처의 설정만 있다
     * @throws TriggerRefused 읽을 수 없다
     */
    default void check(QuringTrigger candidate) {
    }

    /** 만들거나 켤 때 — 이미 지난 사건이 발화하지 않게 자리를 지금에 둔다. 트리거의 칸을 고칠 뿐 저장하지 않는다. */
    void arm(QuringTrigger trigger, LocalDateTime now);

    /** 이 출처의 켜진 트리거 모두 — tick 마다 lease 를 쥐지 않은 인스턴스에서도 부른다. 인스턴스마다 쥐는 것(구독)을 여기서 맞춘다. */
    default void watch(List<QuringTrigger> on) {
    }

    /** {@link #poll} 앞에 한 번 — 밖을 읽는 출처가 트리거들을 나란히 읽어 둔다. */
    default void prepare(List<QuringTrigger> on, LocalDateTime now) {
    }

    /** @param wake tick 을 기다리지 않고 살필 것이 생기면 부른다. 막지 않는다 */
    default void onDue(Runnable wake) {
    }

    default void close() {
    }

    /**
     * 이 tick 에 발화할 사건, 차례대로 — 많아야 {@code budget} 개({@link TriggerEvent#cursor} 가 있는 사건은 더 와도 된다 — 잘린 자리까지만
     * 커서가 간다). 돌려준 사건을 모두 다룬 뒤에만 {@link Polled} 의 자리를 적는다: 그
     * 사이에 멈추면 다음 tick 이 같은 사건을 다시 보고, 이미 발화한 사건은 발화 표가 거른다.
     */
    Polled poll(QuringTrigger trigger, LocalDateTime now, int budget);

    /**
     * @param cursorAt   옮길 TURN_ENDED 의 읽은 자리. 그대로면 null
     * @param nextFireAt 옮길 SCHEDULE 의 다음 시각, MCP 의 다음 읽기. SCHEDULE 이 그대로면 null
     * @param read       밖을 읽었다 — 커서와 읽은 때를 적는다
     * @param failure    읽지 못한 까닭 — 사건도 커서의 움직임도 없다. 읽었으면 null
     */
    record Polled(List<TriggerEvent> events, LocalDateTime cursorAt, LocalDateTime nextFireAt, boolean read,
                  String failure) {

        static final Polled NOTHING = new Polled(List.of(), null, null);

        Polled(List<TriggerEvent> events, LocalDateTime cursorAt, LocalDateTime nextFireAt) {
            this(events, cursorAt, nextFireAt, false, null);
        }

        static Polled read(List<TriggerEvent> events, LocalDateTime next) {
            return new Polled(events, null, next, true, null);
        }

        static Polled failed(String reason, LocalDateTime next) {
            return new Polled(List.of(), null, next, true, reason);
        }
    }

    /**
     * 발화 하나를 일으키는 사건.
     *
     * @param key    출처가 붙인 열쇠 — 트리거에 사건 열쇠 자리가 없을 때 그 트리거 안에서 사건을 가른다. 같은 열쇠는 한 번만 발화한다(200자 안)
     * @param item   사건의 JSON — 트리거가 정한 자리의 사건 열쇠·대상 열쇠를 여기서 읽는다. 없으면 null
     * @param block  턴의 첫 말 끝에 붙는 사건의 글
     * @param turn   끝난 턴이 사건이면 그 턴 — 발화 때 주인이 그 턴을 읽을 수 있는지 다시 잰다. 아니면 null
     * @param cursor 이 사건까지 다뤘을 때 설 MCP 의 커서(JSON 글). 다른 출처면 null
     */
    record TriggerEvent(String key, JsonNode item, String block, PersonTurn turn, String cursor) {

        TriggerEvent(String key, JsonNode item, String block, PersonTurn turn) {
            this(key, item, block, turn, null);
        }

        TriggerEvent(String key, String block, PersonTurn turn) {
            this(key, null, block, turn, null);
        }
    }

    static ObjectNode item(String field, String value) {
        return JsonMappers.DEFAULT.createObjectNode().put(field, value);
    }
}
