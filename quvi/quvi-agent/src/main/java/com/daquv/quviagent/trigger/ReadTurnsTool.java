package com.daquv.quviagent.trigger;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;

/**
 * 끝난 사람의 턴을 읽는다 — 하나({@code workflowId})이거나 끝난 때의 창. 이 턴을 연 사람이 읽을 수 있는 턴만, 결과 행 없이.
 */
final class ReadTurnsTool implements ToolHandler {

    static final String NAME = "ReadTurns";
    static final int DEFAULT_LIMIT = 50;

    private final TurnSight sight;
    private final String person;
    private final Long universeId;
    private final ZoneId zone;
    private final Clock clock;

    /** @param universeId 대화가 선 Universe — {@code scope=universe} 가 읽는 곳. null 이면 어느 Universe 에도 서지 않았다 */
    ReadTurnsTool(TurnSight sight, String person, Long universeId, ZoneId zone, Clock clock) {
        this.sight = sight;
        this.person = person;
        this.universeId = universeId;
        this.zone = zone;
        this.clock = clock;
    }

    static ToolDefinition definition() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("workflowId", Map.of("type", "string", "description", "One turn — e.g. the workflowId in a "
                + "Conversation Trigger's event. When given, the window arguments are ignored"));
        properties.put("since", Map.of("type", "string", "description", "Window start: turns that ended after this "
                + "time. ISO-8601 date-time with offset, or a local date-time or date read in this person's time "
                + "zone. Default: 24 hours ago"));
        properties.put("limit", Map.of("type", "integer", "minimum", 1, "maximum", TurnSight.MAX_WINDOW,
                "description", "At most this many turns, oldest end first. Default " + DEFAULT_LIMIT));
        properties.put("scope", Map.of("type", "string", "enum", List.of("mine", "universe"), "description",
                "mine (default): turns this person asked, in any Universe; universe: every person's turns in this "
                        + "conversation's Universe — only for a System Admin or a Universe Admin of that Universe"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        return ToolDefinition.builder()
                .name(NAME)
                .description("Reads finished turns of people that this person may read — their own, or, for a "
                        + "System Admin or a Universe Admin, other people's turns in that Admin's Universe. Turns a "
                        + "Conversation Trigger opened are not people's questions and never appear. A turn asked in a "
                        + "room between people is read only by the person who asked it. Each turn has "
                        + "workflowId, sessionId, person, universeId, status (completed, interrupted, failed), endedAt, "
                        + "question (what the person typed to open it), clarifications (questions the agent asked "
                        + "back, with the person's answers), earlierQuestions (up to 3 questions asked before it in "
                        + "the same conversation), answer (the last 1,500 characters of the final answer; "
                        + "answerTruncated when cut), sql (each statement the turn ran, with succeeded and rowCount) "
                        + "and the judgements already recorded on it (analysisIntent, starterRating — see "
                        + "RecordTurnJudgement). Result rows are never returned. A workflowId this person may not "
                        + "read answers exactly as one that does not exist. A window returns turns, count, more (true "
                        + "when more turns ended after the last one) and nextSince (pass it as since to read on)")
                .parameters(schema)
                .build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        if (person == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "No person opened this turn.");
        }
        String workflowId = EditTriggerTool.text(arguments, "workflowId");
        if (workflowId != null) {
            Optional<Map<String, Object>> turn = sight.one(person, workflowId.strip(), zone);
            if (turn.isEmpty()) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "No finished turn you may read has "
                        + "workflowId '" + workflowId.strip() + "'.");
            }
            return ToolResponse.success(Map.of("turns", List.of(turn.get()), "count", 1));
        }
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime since;
        try {
            since = since(EditTriggerTool.text(arguments, "since"), now);
        } catch (DateTimeParseException e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "since must be an ISO-8601 date-time or date, "
                    + "e.g. 2026-12-01T09:00:00+09:00 or 2026-12-01");
        }
        int limit = arguments.get("limit") instanceof Number n ? n.intValue() : DEFAULT_LIMIT;
        if (limit < 1 || limit > TurnSight.MAX_WINDOW) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "limit is 1 to " + TurnSight.MAX_WINDOW);
        }
        String scope = EditTriggerTool.text(arguments, "scope");
        boolean universe = scope != null && "universe".equals(scope.strip().toLowerCase(Locale.ROOT));
        if (scope != null && !universe && !"mine".equals(scope.strip().toLowerCase(Locale.ROOT))) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "scope must be mine or universe");
        }
        if (universe && universeId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "This conversation stands in no Universe; "
                    + "use scope mine.");
        }
        if (universe && !sight.readsUniverse(person, universeId)) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, "Only a System Admin or a Universe Admin of this "
                    + "conversation's Universe reads other people's turns; use scope mine.");
        }
        TurnSight.Window window = sight.window(person, universe ? universeId : null, since, now, limit, zone);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("turns", window.turns());
        data.put("count", window.turns().size());
        data.put("more", window.more());
        data.put("nextSince", window.more() ? ListTriggersTool.at(window.lastEndedAt(), zone) : null);
        return ToolResponse.success(data);
    }

    private LocalDateTime since(String given, LocalDateTime nowUtc) {
        if (given == null) {
            return nowUtc.minusHours(24);
        }
        String s = given.strip();
        try {
            return OffsetDateTime.parse(s).atZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        } catch (DateTimeParseException e) {
            // 시간대 없는 값은 이 사람의 시간대로 읽는다.
        }
        try {
            return LocalDateTime.parse(s).atZone(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        } catch (DateTimeParseException e) {
            return LocalDate.parse(s).atStartOfDay(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        }
    }
}
