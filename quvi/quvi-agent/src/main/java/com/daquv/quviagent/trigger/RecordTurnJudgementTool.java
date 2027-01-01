package com.daquv.quviagent.trigger;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.store.FinishedTurns.PersonTurn;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;

/**
 * 끝난 사람의 턴에 판정을 남긴다 — analysis intent 와 시작 질문 평가. 이 턴을 연 사람이 읽을 수 있는 턴에만, 한 번만: 남은 값은 덮지
 * 않는다. 평가의 모양은 그 턴의 줄에 남던 시작 질문 평가(JSON)와 같다.
 */
final class RecordTurnJudgementTool implements ToolHandler {

    static final String NAME = "RecordTurnJudgement";
    static final List<String> INTENTS = List.of("analysis", "not_analysis");
    static final List<String> DATE_KINDS = List.of("PERIOD", "RELATIVE", "ANCHOR", "OTHER");
    private static final String METHOD = "GENERATION";

    private final TurnSight sight;
    private final SessionStore store;
    private final String person;

    RecordTurnJudgementTool(TurnSight sight, SessionStore store, String person) {
        this.sight = sight;
        this.store = store;
        this.person = person;
    }

    static ToolDefinition definition() {
        Map<String, Object> date = new LinkedHashMap<>();
        date.put("type", "object");
        date.put("required", List.of("phrase", "kind"));
        date.put("properties", Map.of(
                "phrase", Map.of("type", "string", "description", "The date expression as written in the question"),
                "kind", Map.of("type", "string", "enum", DATE_KINDS),
                "period", Map.of("type", "string", "description", "The period it means, when it names one")));
        Map<String, Object> rating = new LinkedHashMap<>();
        rating.put("type", "object");
        rating.put("required", List.of("score", "readsAlone", "namesNoOne"));
        Map<String, Object> ratingProps = new LinkedHashMap<>();
        ratingProps.put("score", Map.of("type", "integer", "minimum", 1, "maximum", 5, "description",
                "How worth asking the question is as a Starter Question, 1 (not) to 5 (very)"));
        ratingProps.put("readsAlone", Map.of("type", "boolean", "description", "The question reads on its own, "
                + "without the conversation before it"));
        ratingProps.put("namesNoOne", Map.of("type", "boolean", "description", "The question names no person"));
        ratingProps.put("dates", Map.of("type", "array", "items", date, "description", "The question's date "
                + "expressions — only for a score of 3 or more on a question that reads alone and names no one"));
        ratingProps.put("queryShapes", Map.of("type", "array", "items", Map.of("type", "string"), "description",
                "The shapes of the turn's SQL the rating looked at"));
        ratingProps.put("dataQuestions", Map.of("type", "integer", "minimum", 0, "description", "How many data "
                + "questions of the turn succeeded"));
        rating.put("properties", ratingProps);
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("workflowId", Map.of("type", "string", "description", "The finished turn, from ReadTurns"));
        properties.put("analysisIntent", Map.of("type", "string", "enum", INTENTS, "description", "Whether the "
                + "turn's question asks for analysis"));
        properties.put("starterRating", rating);
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("workflowId"));
        schema.put("properties", properties);
        return ToolDefinition.builder()
                .name(NAME)
                .description("Records a judgement on a finished turn this person may read (see ReadTurns): "
                        + "analysisIntent, starterRating, or both. Each is written once — a value already recorded is "
                        + "kept and reported back, not overwritten; ReadTurns shows what is recorded. Refused for a "
                        + "turn this person may not read, which answers exactly as one that does not exist. Returns, "
                        + "for each given judgement, whether it was recorded or was already there")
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
        if (workflowId == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'workflowId' is required");
        }
        String intent = EditTriggerTool.text(arguments, "analysisIntent");
        Object ratingArg = arguments.get("starterRating");
        if (intent == null && ratingArg == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "Give analysisIntent, starterRating or both.");
        }
        if (intent != null && !INTENTS.contains(intent.strip())) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "analysisIntent must be one of " + INTENTS);
        }
        String rating = null;
        if (ratingArg != null) {
            try {
                rating = rating(ratingArg);
            } catch (IllegalArgumentException e) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getMessage());
            }
        }
        Optional<PersonTurn> turn = sight.visible(person, workflowId.strip());
        if (turn.isEmpty()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "No finished turn you may read has workflowId '"
                    + workflowId.strip() + "'. Nothing was written.");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("workflowId", turn.get().workflowId());
        if (intent != null) {
            data.put("analysisIntent", store.recordAnalysisIntentOnce(turn.get().workflowId(), intent.strip())
                    ? "recorded" : "already recorded: " + turn.get().analysisIntent());
        }
        if (rating != null) {
            data.put("starterRating", store.recordStarterRatingOnce(turn.get().workflowId(), rating)
                    ? "recorded" : "already recorded: " + turn.get().starterRating());
        }
        return ToolResponse.success(data);
    }

    // 시작 질문 평가의 칸 차례 그대로 — 이 agent 의 평가가 남기던 JSON 과 같은 이름이다.
    private static String rating(Object given) {
        if (!(given instanceof Map<?, ?> r)) {
            throw new IllegalArgumentException("starterRating must be an object");
        }
        if (!(r.get("score") instanceof Number score) || score.intValue() < 1 || score.intValue() > 5) {
            throw new IllegalArgumentException("starterRating.score must be an integer 1 to 5");
        }
        if (!(r.get("readsAlone") instanceof Boolean readsAlone) || !(r.get("namesNoOne") instanceof Boolean namesNoOne)) {
            throw new IllegalArgumentException("starterRating.readsAlone and starterRating.namesNoOne must be booleans");
        }
        List<Map<String, Object>> dates = new ArrayList<>();
        if (r.get("dates") instanceof List<?> given2) {
            for (Object d : given2) {
                if (!(d instanceof Map<?, ?> dm) || !(dm.get("phrase") instanceof String phrase)
                        || !(dm.get("kind") instanceof String kind) || !DATE_KINDS.contains(kind)) {
                    throw new IllegalArgumentException("each starterRating.dates item needs phrase and kind "
                            + DATE_KINDS);
                }
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("phrase", phrase);
                out.put("kind", kind);
                out.put("period", dm.get("period") instanceof String p ? p : null);
                dates.add(out);
            }
        }
        List<String> shapes = new ArrayList<>();
        if (r.get("queryShapes") instanceof List<?> given3) {
            given3.forEach(s -> {
                if (s instanceof String text) {
                    shapes.add(text);
                }
            });
        }
        int dataQuestions = r.get("dataQuestions") instanceof Number n ? Math.max(0, n.intValue()) : 0;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("score", score.intValue());
        out.put("readsAlone", readsAlone);
        out.put("namesNoOne", namesNoOne);
        out.put("dates", dates);
        out.put("promptVersion", null);
        out.put("model", null);
        out.put("method", METHOD);
        out.put("queryShapes", shapes);
        out.put("dataQuestions", dataQuestions);
        String json;
        try {
            json = JsonMappers.DEFAULT.writeValueAsString(out);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("starterRating could not be written as JSON");
        }
        if (json.getBytes(StandardCharsets.UTF_8).length > SessionStore.STARTER_RATING_MAX_BYTES) {
            throw new IllegalArgumentException("starterRating is larger than " + SessionStore.STARTER_RATING_MAX_BYTES
                    + " bytes as JSON; shorten queryShapes");
        }
        return json;
    }
}
