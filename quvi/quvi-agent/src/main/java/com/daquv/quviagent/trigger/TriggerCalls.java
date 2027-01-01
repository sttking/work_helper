package com.daquv.quviagent.trigger;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.function.Supplier;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 밖의 호출 하나 — {@link TriggerSourceKind#CALL} 트리거를 그 호출 key 로 발화한다. quvi-data 의 Conversation Trigger 호출과 같은
 * 차례다: key 가 무엇보다 먼저이고(틀리면 401, 없는 트리거도 같은 답이라 남은 트리거가 있는지 알 수 없다), 본문은 그 뒤에 읽는다.
 */
final class TriggerCalls {

    static final int MAX_BODY_BYTES = 16 * 1024;
    static final Duration MIN_GAP = Duration.ofSeconds(60);

    /**
     * @param status     HTTP 상태
     * @param code       거절의 코드. 받았으면 null
     * @param fireId     받은 발화. 거절이면 null
     * @param fireStatus 받은 발화의 지금 상태. 거절이면 null
     * @param retryAfter 429 면 다시 부를 수 있을 때까지의 초
     * @param workflowId 받은 발화가 연 턴. 턴을 열지 못했으면 null
     * @param moved      호출이 닿은 트리거가 quvi-data 에서 옮겨 온 것이고 옛 id 로 불렸다 — 옛 주소를 부른 쪽이 읽던 꼴로도 답한다
     */
    record Answer(int status, String code, String message, Long fireId, FireStatus fireStatus, Long retryAfter,
                  String workflowId, boolean moved) {

        static Answer refused(int status, String code, String message) {
            return new Answer(status, code, message, null, null, null, null, false);
        }
    }

    private final TriggerRecords records;
    private final TriggerFiring firing;
    private final ObjectMapper json;
    private final Clock clock;

    TriggerCalls(TriggerRecords records, TriggerFiring firing, ObjectMapper json, Clock clock) {
        this.records = records;
        this.firing = firing;
        this.json = json;
        this.clock = clock;
    }

    /** @param body 본문을 상한 + 1 byte 까지 읽는다 — key 가 맞을 때만 부른다 */
    Answer call(String id, String key, Supplier<byte[]> body) {
        Optional<Long> numeric = parse(id);
        // 숫자가 아닌 id 는 옮겨 온 트리거의 옛 id 다 — 밖이 쥔 주소가 그대로 맞는다.
        boolean legacy = numeric.isEmpty();
        Optional<QuringTrigger> found = (legacy ? records.findLegacy(id) : records.find(numeric.get()))
                .filter(t -> t.getSourceKind() == TriggerSourceKind.CALL)
                .filter(t -> CallKeys.matches(key, t.getCallKeyHash()));
        if (found.isEmpty()) {
            return Answer.refused(401, "trigger.unauthorized", "the trigger id or its call key is not right");
        }
        QuringTrigger trigger = found.get();
        // 본문을 넘기지 않는 트리거(옮겨 온 옛 설정)는 본문을 읽지 않는다 — 크기도 모양도 보지 않는다.
        boolean reads = trigger.readsBody();
        byte[] bytes = reads ? body.get() : new byte[0];
        if (bytes.length > MAX_BODY_BYTES) {
            return Answer.refused(413, "trigger.bodyTooLarge", "the body is larger than " + MAX_BODY_BYTES + " bytes");
        }
        String text = new String(bytes, StandardCharsets.UTF_8);
        JsonNode item = null;
        if (!text.isBlank()) {
            try {
                item = json.readTree(text);
            } catch (JsonProcessingException e) {
                return Answer.refused(400, "trigger.bodyNotJson", "the body must be JSON or empty");
            }
        }
        if (!trigger.on()) {
            return off();
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if (records.firesSince(trigger.getTriggerId(), now.minus(MIN_GAP)) > 0) {
            return tooSoon();
        }
        // 같은 분에 온 두 호출은 열쇠가 같아 하나만 선다 — 위의 셈과 함께 60초에 한 번을 지킨다.
        String eventKey = "call:" + now.toEpochSecond(ZoneOffset.UTC) / MIN_GAP.toSeconds();
        String block = reads ? TriggerMessages.callBlock(text.isBlank() ? null : text) : TriggerMessages.callBlockWithoutBody();
        TriggerFiring.Fired fired = firing.fire(trigger, new TriggerSource.TriggerEvent(eventKey, item, block, null));
        if (fired.outcome() == TriggerFiring.Outcome.LAPSED) {
            return off();
        }
        // 본문이 사건 열쇠를 대는 트리거는 같은 사건의 두 번째 호출을 앞의 발화로 답한다 — 부른 쪽이 다시 보낸 것이다.
        String named = ItemPaths.key(item, trigger.getEventKeyPath());
        Optional<QuringTriggerFire> fire = fired.fireId() != null ? records.fire(fired.fireId())
                : named == null ? Optional.empty() : records.fire(trigger.getTriggerId(), named);
        if (fire.isEmpty()) {
            return tooSoon();
        }
        FireStatus status = fire.map(QuringTriggerFire::getStatus).orElse(FireStatus.STARTED);
        return new Answer(202, null, null, fire.get().getFireId(), status, null,
                fire.map(QuringTriggerFire::getWorkflowId).orElse(null), legacy);
    }

    private static Answer off() {
        return Answer.refused(409, "trigger.off", "the trigger is switched off");
    }

    private static Answer tooSoon() {
        return new Answer(429, "trigger.tooSoon", "one call per trigger per " + MIN_GAP.toSeconds() + " seconds",
                null, null, MIN_GAP.toSeconds(), null, false);
    }

    private static Optional<Long> parse(String id) {
        try {
            return Optional.of(Long.parseLong(id));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
