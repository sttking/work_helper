package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.service.notification.NotificationContent;
import com.daquv.quvi.service.notification.NotificationGate;
import com.daquv.quvi.service.notification.NotificationOutcome;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 운영자가 Notification 받는 곳으로 건 구독의 알림을 {@link NotificationGate} 에 넘긴다 — 나가도 되는가(받는 곳의 SQL 조건·중복
 * 억제·하루 상한)는 문이 정하고, 통로(메일·Webhook)도 문이 고른다. 이 클래스는 통로를 모른다.
 *
 * <p>문은 구독한 운영자의 신원과 그 사람이 구독할 때 실어 온 Request Attribute 로 부른다 — 받는 곳의 조건이 그 신원으로 돈다.
 *
 * <p>문의 답은 다시 보내지 않는다. 보류는 문이 제 일을 한 것이라 넘긴 것으로 보고, 거절은 실패로 남긴다 — 다시 부르면 받는 곳의
 * 조건이 다시 돌고 보류 건수가 한 번 더 센다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class McpEventRecipientDelivery implements McpEventDelivery {

    static final String SOURCE_PREFIX = "MCP Event ";
    static final String ACTOR = "mcp-event";
    static final String COUNT_COLUMN = "행 수";

    private final NotificationGate gate;
    private final McpEventEvaluator evaluator;
    private final McpEventStore store;

    @Override
    public boolean handles(McpEventSubscription subscription) {
        return subscription.getMode() == McpEventSubscription.Mode.RECIPIENT;
    }

    @Override
    public Result deliver(McpEventSubscription s, McpEventSubscription.Occurrence occurrence, String cursor) {
        McpEventCondition condition = store.conditions(s.getUniverseId()).stream()
                .filter(c -> c.getId().equals(s.getConditionId())).findFirst().orElse(null);
        NotificationContent content = contentOf(condition, s, occurrence);
        NotificationOutcome outcome;
        try {
            outcome = evaluator.asPerson(s.getUserId(), s.getRequestAttributes(),
                    () -> gate.send(s.getUniverseId(), s.getUserId(), s.getRecipient(), content));
        } catch (McpEventEvaluator.AccountGone e) {
            // 운영자의 계정이 사라졌다 — 문을 부를 신원이 없다.
            log.info("[mcp-event] 받는 곳으로 넘기지 못함 (subscription={}): {}", s.getId(), e.getMessage());
            return new Result(false, false, false, NotificationOutcome.Status.REFUSED.name(), e.getMessage());
        } catch (RuntimeException e) {
            // detail 은 MCP Event 화면에 나간다 — 원문은 이 log 줄에만 남기고 화면에는 그 줄을 찾는 오류 ID 를 싣는다.
            String errorId = AgentExceptions.newReferenceId();
            log.error("[mcp-event] 받는 곳으로 넘기지 못함 (subscription={}, errorId={})", s.getId(), errorId, e);
            return new Result(false, false, false, NotificationOutcome.Status.REFUSED.name(),
                    McpEventDispatcher.unexpectedFailure(errorId));
        }
        String detail = outcome.reason() == null ? null
                : outcome.reason().code() + (outcome.detail() == null ? "" : " — " + outcome.detail());
        return switch (outcome.status()) {
            case SENT, HELD -> new Result(true, false, false, outcome.status().name(), detail);
            case REFUSED -> new Result(false, false, false, outcome.status().name(), detail);
        };
    }

    /**
     * 조건이 행을 싣는 설정이면 그 행이(구독한 사람에게 가린 그대로) 근거 표가 되고, 행 수만 싣는 설정이면 행 수 한 칸이 근거 표다 —
     * 근거 없는 알림은 문이 거절한다.
     */
    static NotificationContent contentOf(McpEventCondition condition, McpEventSubscription s,
                                         McpEventSubscription.Occurrence occurrence) {
        JsonNode data = occurrence.getData();
        long rowCount = data == null ? 0 : data.path("rowCount").asLong();
        boolean countTruncated = data != null && data.path("countTruncated").asBoolean(false);
        String name = s.getEventName();

        List<String> columns = new ArrayList<>();
        List<Object[]> rows = new ArrayList<>();
        long total;
        JsonNode rowsNode = data == null ? null : data.get("rows");
        if (rowsNode != null && rowsNode.isArray()) {
            data.path("columns").forEach(c -> columns.add(c.asText()));
            for (JsonNode row : rowsNode) {
                Object[] cells = new Object[columns.size()];
                for (int i = 0; i < cells.length; i++) cells[i] = valueOf(row.get(i));
                rows.add(cells);
            }
            total = rowCount;
        } else {
            columns.add(COUNT_COLUMN);
            rows.add(new Object[]{rowCount});
            total = 1;
        }
        List<Boolean> numeric = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            int col = i;
            numeric.add(rows.stream().map(r -> r[col]).filter(v -> v != null).findFirst()
                    .map(v -> v instanceof Number).orElse(false));
        }

        boolean newRows = condition != null && condition.getNotifyOn() == McpEventCondition.Notify.NEW_ROWS;
        String subject = "[QUVI] " + SOURCE_PREFIX + name + (newRows ? " — 새 행 " + rowCount + "건" : " — 조건이 맞았습니다");
        StringBuilder text = new StringBuilder();
        if (condition != null && condition.getDescription() != null) text.append(condition.getDescription()).append("\n");
        text.append(newRows ? "새 행 " : "맞은 행 ").append(rowCount).append(countTruncated ? "건 이상" : "건");
        if (!s.getArguments().isEmpty()) text.append(" (").append(argumentsText(s)).append(")");

        // 같은 SQL·같은 행이면 같은 근거다(중복 억제) — 인자를 채운 SQL 을 넘긴다. 조건이 지워졌으면 이름으로 대신한다.
        String sql;
        try {
            sql = condition == null ? name : McpEventSql.bind(condition.getSql(), condition.getParameters(), s.getArguments());
        } catch (RuntimeException e) {
            sql = name;
        }
        String reference = SOURCE_PREFIX + name + " " + s.getId() + " " + occurrence.getEventId();
        return new NotificationContent(SOURCE_PREFIX + name, subject, text.toString(),
                new NotificationContent.Evidence(sql, columns, numeric, rows, total, reference),
                new NotificationContent.Event(name, s.getId(), occurrence.getTimestamp())).withActor(ACTOR);
    }

    private static String argumentsText(McpEventSubscription s) {
        List<String> parts = new ArrayList<>();
        s.getArguments().forEach((k, v) -> parts.add(k + "=" + v));
        return String.join(", ", parts);
    }

    private static Object valueOf(JsonNode v) {
        if (v == null || v.isNull() || v.isMissingNode()) return null;
        if (v.isNumber()) return v.numberValue();
        if (v.isBoolean()) return v.booleanValue();
        if (v.isTextual()) return v.asText();
        return v.toString();
    }
}
