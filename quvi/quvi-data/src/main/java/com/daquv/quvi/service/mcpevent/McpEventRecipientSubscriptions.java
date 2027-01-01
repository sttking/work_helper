package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.notification.NotificationGate;
import com.daquv.quvi.service.notification.NotificationSettings;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 운영자가 MCP Event 를 Notification 받는 곳으로 구독한다 — 구독한 사람은 그 운영자이고(확인은 그 사람의 신원으로 돈다), 받는
 * 쪽은 주소가 아니라 그 Universe 의 받는 곳 이름이다. 운영자인가는 호출자가 가린다.
 *
 * <p>구독의 정체는 (운영자, 조건, 인자, 받는 곳)이다 — 같은 것을 다시 걸면 새로 만들지 않는다. 운영자가 끊기 전에는 만료되지 않는다.
 */
@Service
@RequiredArgsConstructor
public class McpEventRecipientSubscriptions {

    private final McpEventStore store;
    private final SettingService settingService;
    private final NotificationGate gate;

    /** 이 Universe 에서 고를 수 있는 받는 곳 — 이름·설명·통로. */
    public ArrayNode recipients(String userId) {
        ArrayNode out = JsonMappers.DATE_AS_STRING.createArrayNode();
        for (NotificationSettings.Recipient r : gate.recipients(universeOf(userId))) {
            ObjectNode row = out.addObject();
            row.put("name", r.getName());
            row.put("description", r.getDescription());
            row.put("channel", r.getChannel());
        }
        return out;
    }

    /**
     * @param arguments 조건의 구독 인자 — {@code events/subscribe} 와 같은 규칙으로 검사한다
     * @return 구독 id
     */
    public String subscribe(String userId, String conditionId, JsonNode arguments, String recipientName) {
        Long universeId = universeOf(userId);
        // 읽지 못한 목록은 던진다 — 빈 목록으로 접으면 승인된 조건을 고른 운영자가 "승인된 조건을 고르라" 는 거절을 받는다.
        McpEventCondition condition = store.readableConditions(universeId).stream()
                .filter(c -> c.getId().equals(conditionId)).findFirst()
                .orElseThrow(() -> invalid("choose an approved event condition of this Universe"));
        if (!condition.isEnabled()) throw invalid("the event condition is turned off");
        String recipient = recipientName == null ? "" : recipientName.trim();
        if (gate.recipients(universeId).stream().noneMatch(r -> r.getName().equals(recipient))) {
            throw invalid("choose a Notification recipient of this Universe");
        }
        Map<String, Object> args;
        try {
            args = McpEventSubscriptions.normalized(condition, arguments);
        } catch (McpEventException e) {
            throw invalid(e.getMessage());
        }

        String id = McpEventSubscriptions.idOf(userId, McpEventSubscription.Mode.RECIPIENT, recipient,
                condition.getName(), args);
        McpEventSubscription existing = store.subscription(universeId, id).orElse(null);
        if (existing != null && existing.getCutAt() == null) {
            // 이미 선 구독은 새로 만들지 않되 Request Attribute 만 이번 요청의 값으로 바꾼다 — 상태·발생·전달 위치는 그대로 둔다.
            Map<String, List<String>> attributes = McpEventEvaluator.snapshotOfCurrentAttributes();
            if (store.change(universeId, id, x -> x.setRequestAttributes(attributes)).isPresent()) return id;
            existing = null;
        }
        if (existing != null) store.delete(universeId, id); // 끊었던 것을 다시 걸면 새 구독이다.
        long mine = store.subscriptions(universeId).stream()
                .filter(x -> userId.equals(x.getUserId()) && x.getCutAt() == null).count();
        if (mine >= McpEventSubscriptions.MAX_PER_PERSON) {
            throw invalid("one person holds at most " + McpEventSubscriptions.MAX_PER_PERSON + " subscriptions");
        }

        McpEventSubscription s = new McpEventSubscription();
        s.setId(id);
        s.setUniverseId(universeId);
        s.setConditionId(condition.getId());
        s.setEventName(condition.getName());
        s.setUserId(userId);
        s.setArguments(args);
        s.setMode(McpEventSubscription.Mode.RECIPIENT);
        s.setRecipient(recipient);
        Instant now = Instant.now();
        s.setCreatedAt(now);
        s.setLastSeenAt(now);
        // 운영자의 Request Attribute — 확인과 받는 곳의 조건이 이 값으로 돈다(client 구독이 token 의 값을 담듯).
        s.setRequestAttributes(McpEventEvaluator.snapshotOfCurrentAttributes());
        store.put(s);
        return id;
    }

    private Long universeOf(String userId) {
        Long universeId = settingService.universeIdOf(userId);
        if (universeId == null) throw new BusinessException(ExceptionMessage.NOT_FOUND);
        return universeId;
    }

    private static BusinessException invalid(String reason) {
        return new BusinessException(ExceptionMessage.INVALID_INPUT, reason);
    }
}
