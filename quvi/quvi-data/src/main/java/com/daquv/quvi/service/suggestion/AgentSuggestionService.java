package com.daquv.quvi.service.suggestion;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.nl2sql.prompt.QuestionHistory;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.dto.suggestion.Suggestion.Label;
import com.daquv.quvi.dto.suggestion.Suggestion.Line;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 답하는 agent·Prospector 의 Suggestion 을 받는다 — 운영자 agent 의 편집 도구 호출 한 건, 또는 새 Eval Case 한 건(MCP 로 부른 agent 의 것도). 어느 쪽도 Semantic
 * Layer·custom context·Eval Case 를 쓰지 않는다. 반영은 운영자가 확인 카드를 눌러 한다.
 */
@Service
@RequiredArgsConstructor
public class AgentSuggestionService {

    /** 새 Eval Case Suggestion 의 도구 — 반영 카드는 운영자 agent 의 같은 이름 도구의 카드다. */
    public static final String EVAL_CASE_TOOL = ToolName.SUGGEST_ADD_EVAL_CASE.wire();

    /** 기존 Eval Case 를 고치자·지우자는 Suggestion 의 도구. 겨눈 케이스는 번호가 아니라 질문으로 든다 — 번호는 지우면 바뀐다. */
    public static final String EVAL_CASE_EDIT_TOOL = ToolName.SUGGEST_EDIT_EVAL_CASE.wire();
    public static final String EVAL_CASE_DELETE_TOOL = ToolName.SUGGEST_DELETE_EVAL_CASE.wire();

    /** 겨눈 케이스의 제안 당시 질문 — Branch 마다 행 id 가 달라 반영 때 이 질문으로 그 Branch 의 케이스를 찾는다. */
    public static final String CASE_QUESTION = "caseQuestion";

    // 제안할 수 있는 도구와 그 도구가 대상을 짚는 데 꼭 필요한 인자. 첫 인자가 그 Suggestion 의 자리다.
    // 확인 플래그(confirm)는 Suggestion 에 싣지 않는다 — 반영하는 쪽이 그때 묻는다.
    static final Map<String, List<String>> SUGGESTABLE = new LinkedHashMap<>();

    /** Suggest 도구 이름 → 반영 때 부를 운영자 agent 도구 이름. Suggest 도구의 인자 schema 는 짝의 것과 같다. */
    public static final Map<String, String> SUGGEST_TOOLS = new LinkedHashMap<>();

    static {
        pair(ToolName.SUGGEST_ADD_EXPRESSION, ToolName.ADD_EXPRESSION, "name");
        pair(ToolName.SUGGEST_EDIT_EXPRESSION, ToolName.EDIT_EXPRESSION, "name");
        pair(ToolName.SUGGEST_DELETE_EXPRESSION, ToolName.DELETE_EXPRESSION, "name");
        pair(ToolName.SUGGEST_EDIT_COLUMN, ToolName.EDIT_COLUMN, "columnName");
        pair(ToolName.SUGGEST_EDIT_TABLE, ToolName.EDIT_TABLE, "tableName");
        pair(ToolName.SUGGEST_ADD_JOIN, ToolName.ADD_JOIN, "name");
        pair(ToolName.SUGGEST_EDIT_JOIN, ToolName.EDIT_JOIN, "name");
        pair(ToolName.SUGGEST_DELETE_JOIN, ToolName.DELETE_JOIN, "name");
        pair(ToolName.SUGGEST_ADD_CONTEXT, ToolName.ADD_CONTEXT, "type", "name", "content");
        pair(ToolName.SUGGEST_EDIT_CONTEXT, ToolName.EDIT_CONTEXT, "type", "name");
        pair(ToolName.SUGGEST_DELETE_CONTEXT, ToolName.DELETE_CONTEXT, "type", "name");
    }

    private static void pair(ToolName suggest, ToolName edit, String... targetArgs) {
        SUGGEST_TOOLS.put(suggest.wire(), edit.wire());
        SUGGESTABLE.put(edit.wire(), List.of(targetArgs));
    }

    /** 편집 도구 이름이면 짝인 Suggest 도구의 이름, 아니면 null. 대소문자는 가리지 않는다. */
    public static String suggestOf(String editTool) {
        if (editTool == null) return null;
        return SUGGEST_TOOLS.entrySet().stream()
                .filter(e -> e.getValue().equalsIgnoreCase(editTool.trim()))
                .map(Map.Entry::getKey).findFirst().orElse(null);
    }

    /** Suggest 도구 이름이면 짝의 이름, 아니면 null. 대소문자는 가리지 않는다. */
    public static String editOf(String suggestTool) {
        if (suggestTool == null) return null;
        return SUGGEST_TOOLS.entrySet().stream()
                .filter(e -> e.getKey().equalsIgnoreCase(suggestTool.trim()))
                .map(Map.Entry::getValue).findFirst().orElse(null);
    }

    // 답하는 agent 가 부를 수 있는 Suggest 도구 전부 — 편집 Suggest 열한 개와 새 Eval Case Suggest.
    public static boolean isSuggestTool(String toolName) {
        return editOf(toolName) != null || ToolName.SUGGEST_ADD_EVAL_CASE.matches(toolName);
    }

    private static final List<String> NOT_CARRIED = List.of("confirm");

    // 권한 칸 — 답하는 agent 와 Prospector 는 GetTableSchema 에서 Access Rule·Masking·key 이름을 읽지 못하니 그 지금 값을
    // 모른 채 바꾸자고 할 수 없다. 이 칸은 편집 도구의 카드에서 사람이 누를 때만 바뀐다.
    public static final Set<String> PERMISSION_ARGS = Set.of("accessRules", "maskLevel", "maskFormat", "maskSamples",
            "maskPolicy", "encryptionKeyName", "decryptionKeyName");
    // Schema·Database 덮어쓰기 — 사람이 Semantic Layer 화면에서 정하는 물리 좌표라 EditTable 도 agent 의 호출을 거절한다.
    // 제안에 실리면 반영 때 질의가 조용히 다른 테이블을 읽는다.
    public static final Set<String> SCREEN_ONLY_ARGS = Set.of("schemaName", "dbName");
    // 여럿을 한 번에 쓰는 목록 칸 — Suggestion 은 자리 하나(한 컬럼)를 겨눈 제안이라 목록은 싣지 않는다.
    public static final Set<String> LIST_ARGS = Set.of("columns");

    private final SuggestionStore store;
    private final SettingService settingService;
    private final WorkflowRepository workflowRepository;
    private final NewItemIdentity newItemIdentity;
    private final SemanticLayerService semanticLayerService;

    /** 받을 수 없는 Suggestion — 그 까닭을 agent 가 읽고 고친다. */
    public static class Refused extends RuntimeException {
        public Refused(String message) {
            super(message);
        }
    }

    /**
     * 편집 도구 호출 한 건을 Suggestion 으로 남긴다.
     *
     * @return 붙은 후보. 도구·인자가 받을 수 없는 모양이면 {@link Refused}
     */
    public Suggestion suggestEdit(String workflowId, String userId, String question,
                                               List<QuestionHistory.Answered> answered, String tool,
                                               Map<String, Object> arguments, String reason, String said) {
        return suggestEdit(null, workflowId, userId, question, answered, tool, arguments, reason, said);
    }

    /** @param turnUniverseId 원 turn 이 답한 Universe(turn state 의 것). null 이면 묻는 사람의 지금 배정 */
    public Suggestion suggestEdit(Long turnUniverseId, String workflowId, String userId, String question,
                                  List<QuestionHistory.Answered> answered, String tool,
                                  Map<String, Object> arguments, String reason, String said) {
        return suggestEdit(answering(Suggestion.Source.SQL_AGENT, turnUniverseId, workflowId, userId, question, answered),
                tool, arguments, reason, said);
    }

    /**
     * 누가 어느 turn 에 대고 남기나. Universe 는 원 turn 의 것이다.
     *
     * @param context 판정 재료로 붙는 원 대화 조각 — 사용자가 말한 것만
     */
    public record SuggestionTurn(Suggestion.Source source, Long universeId, String workflowId, String userId,
                         List<Line> context) {}

    // Universe 는 원 turn 의 것이다 — 묻는 사람의 지금 배정을 읽으면, 되물음으로 멈춘 사이 재배정된 사람의 turn 이 옛 Universe
    // 에서 답하고 Suggestion 은 새 Universe 에 남아 그 Universe 의 운영자가 남의 Semantic Layer 를 겨눈 카드를 본다.
    private SuggestionTurn answering(Suggestion.Source source, Long turnUniverseId, String workflowId, String userId,
                             String question, List<QuestionHistory.Answered> answered) {
        if (source == Suggestion.Source.SQL_AGENT) {
            requireUserTurn(workflowId);
        }
        Long universeId = turnUniverseId != null ? turnUniverseId : settingService.universeIdOf(userId);
        return new SuggestionTurn(source, universeId, workflowId, userId, context(question, answered));
    }

    // 재료는 사용자가 자기 일을 하며 남긴 것뿐이다 — Eval·Gold 재실행·Conversation Trigger 처럼 같은 answering agent 를
    // 돌린 내부 turn 은 질문도 되물음 답도 사람이 한 말이 아니고, 큐가 줄 세우는 같은 자리·묻는 사람 수만 부풀린다. 사용자 turn 은
    // 사람의 질의 진입 유형이다(chat·API·밖의 MCP client).
    private void requireUserTurn(String workflowId) {
        String type = workflowId == null ? null
                : workflowRepository.findById(workflowId).map(Workflow::getWorkflowType).orElse(null);
        if (!WorkflowType.isUserQuestion(type)) {
            throw new Refused("Suggestions come only from a user's own turn; this turn is " + type
                    + " (a test or internal run), so nothing was queued");
        }
    }

    public Suggestion suggestEdit(SuggestionTurn turn, String tool, Map<String, Object> arguments, String reason,
                                  String said) {
        String canonical = canonicalTool(tool);
        if (canonical == null) {
            throw new Refused("tool must be one of " + SUGGESTABLE.keySet());
        }
        if (reason == null || reason.isBlank()) {
            throw new Refused("reason is required — the operator decides on it");
        }
        Map<String, Object> carried = new LinkedHashMap<>(arguments == null ? Map.of() : arguments);
        NOT_CARRIED.forEach(carried::remove);
        List<String> permission = carried.keySet().stream().filter(PERMISSION_ARGS::contains).sorted().toList();
        if (!permission.isEmpty()) {
            throw new Refused(permission + " are not suggested — Access Rules, Masking and key names change only on "
                    + "the operator's card");
        }
        List<String> screenOnly = carried.keySet().stream().filter(SCREEN_ONLY_ARGS::contains).sorted().toList();
        if (!screenOnly.isEmpty()) {
            throw new Refused(screenOnly + " are not suggested — a person sets them on the Semantic Layer screen");
        }
        List<String> lists = carried.keySet().stream().filter(LIST_ARGS::contains).sorted().toList();
        if (!lists.isEmpty()) {
            throw new Refused(lists + " are not suggested — a Suggestion targets one place; suggest each edit on its own");
        }
        List<String> missing = SUGGESTABLE.get(canonical).stream()
                .filter(k -> blank(carried.get(k)))
                .toList();
        if (!missing.isEmpty()) {
            throw new Refused("arguments for " + canonical + " need " + missing
                    + " — the same arguments that tool takes");
        }
        requireSuggestionTurn(turn);
        refuseWhatTheSaveRefuses(turn, canonical, carried);
        String place = placeOf(canonical, carried);
        return store.appendUnless(pending(turn, canonical, carried, place, reason, said),
                queue -> refuseDuplicate(turn, canonical, place, carried, queue));
    }

    /**
     * 새 Eval Case 한 건을 Suggestion 으로 남긴다. 칸은 운영자 agent 의 SuggestAddEvalCase 가 받는 이름 그대로다 — 반영 카드가
     * 그 도구의 카드라서다. 같은 질문을 겨눈 것끼리 같은 자리로 센다.
     *
     * @param values 칸 값(사유·사용자의 말은 빼고). 모양 검사는 호출자가 끝낸 것
     */
    public Suggestion suggestEvalCase(Suggestion.Source source, String workflowId, String userId, String question,
                                      List<QuestionHistory.Answered> answered, Map<String, Object> values,
                                      String reason, String said) {
        return suggestEvalCase(source, null, workflowId, userId, question, answered, values, reason, said);
    }

    /** @param turnUniverseId 원 turn 이 답한 Universe(turn state 의 것). null 이면 묻는 사람의 지금 배정 */
    public Suggestion suggestEvalCase(Suggestion.Source source, Long turnUniverseId, String workflowId, String userId,
                                      String question, List<QuestionHistory.Answered> answered,
                                      Map<String, Object> values, String reason, String said) {
        return suggestEvalCase(answering(source, turnUniverseId, workflowId, userId, question, answered), values,
                reason, said);
    }

    public Suggestion suggestEvalCase(SuggestionTurn turn, Map<String, Object> values, String reason, String said) {
        if (values == null || blank(values.get("question"))) {
            throw new Refused("question is required — the standalone question with the conditions the user settled");
        }
        if (blank(values.get("goldSql"))) {
            throw new Refused("goldSql is required — the SQL that answers the question");
        }
        if (reason == null || reason.isBlank()) {
            throw new Refused("reason is required — which conditions the user settled and how");
        }
        requireSuggestionTurn(turn);
        Map<String, Object> carried = new LinkedHashMap<>(values);
        String place = String.valueOf(values.get("question")).trim();
        return store.appendUnless(pending(turn, EVAL_CASE_TOOL, carried, place, reason, said),
                queue -> refuseDuplicate(turn, EVAL_CASE_TOOL, place, carried, queue));
    }

    /**
     * 기존 Eval Case 하나를 고치자·지우자는 Suggestion 을 남긴다. 겨눈 자리는 그 케이스의 질문이라 같은 질문의 새 케이스
     * Suggestion 과 같은 자리로 센다.
     *
     * @param tool      {@link #EVAL_CASE_EDIT_TOOL} 또는 {@link #EVAL_CASE_DELETE_TOOL}
     * @param arguments 바꾸자는 칸 값(고치는 경우)이나 지우는 케이스의 제안 당시 모습 — {@link #CASE_QUESTION} 은 여기서 붙인다
     */
    public Suggestion suggestEvalCaseChange(Suggestion.Source source, String workflowId, String userId, String tool,
                                            String caseQuestion, Map<String, Object> arguments, String reason,
                                            String said) {
        if (!EVAL_CASE_EDIT_TOOL.equalsIgnoreCase(tool) && !EVAL_CASE_DELETE_TOOL.equalsIgnoreCase(tool)) {
            throw new Refused("tool must be " + EVAL_CASE_EDIT_TOOL + " or " + EVAL_CASE_DELETE_TOOL);
        }
        if (blank(caseQuestion)) {
            throw new Refused("the Eval Case's question is required — Apply finds the case by it");
        }
        if (reason == null || reason.isBlank()) {
            throw new Refused("reason is required — the operator decides on it");
        }
        SuggestionTurn turn = new SuggestionTurn(source, settingService.universeIdOf(userId), workflowId, userId,
                List.of());
        requireSuggestionTurn(turn);
        Map<String, Object> carried = new LinkedHashMap<>();
        carried.put(CASE_QUESTION, caseQuestion.trim());
        if (arguments != null) {
            carried.putAll(arguments);
        }
        String canonical = EVAL_CASE_EDIT_TOOL.equalsIgnoreCase(tool) ? EVAL_CASE_EDIT_TOOL : EVAL_CASE_DELETE_TOOL;
        return store.appendUnless(pending(turn, canonical, carried, caseQuestion.trim(), reason, said),
                queue -> refuseDuplicate(turn, canonical, caseQuestion.trim(), carried, queue));
    }

    private static Suggestion pending(SuggestionTurn turn, String tool, Map<String, Object> arguments, String place,
                                      String reason, String said) {
        return Suggestion.pending(turn.source(), turn.universeId(), turn.workflowId(), turn.userId(), tool,
                arguments, place, reason.trim(), trimmed(said), turn.context());
    }

    private static void requireSuggestionTurn(SuggestionTurn turn) {
        if (turn.universeId() == null || turn.workflowId() == null) {
            throw new Refused("No Universe is set for this user.");
        }
    }

    // 식이 main 에서 저장 검사에 걸리는 새 Expression·Join 은 [Apply] 가 저장하지 못한다 — 큐에 두면 사람이 열어 보고 버리는 일만 는다.
    // 거절 문구를 돌려주니 남긴 쪽이 이름을 읽어 고쳐 다시 낼 수 있다. 이름이 main 에 이미 있는 것은 refuseDuplicate 의 거절이 먼저다.
    // 검사는 Semantic Layer 를 읽고 SQL 을 분석해 느릴 수 있어 큐의 잠금 밖에서 돈다.
    private void refuseWhatTheSaveRefuses(SuggestionTurn turn, String tool, Map<String, Object> arguments) {
        boolean expression = ToolName.ADD_EXPRESSION.matches(tool);
        if (!expression && !ToolName.ADD_JOIN.matches(tool)) return;
        if (newItemIdentity.takenOnMain(turn.universeId(), tool, arguments) != null) return;
        Long main = newItemIdentity.mainOf(turn.universeId());
        if (main == null) return;
        String name = text(arguments.get("name"));
        String expr = text(arguments.get("expr"));
        String refusal = expression
                ? semanticLayerService.refusalOfNewExpression(main, name, expr,
                        Boolean.TRUE.equals(arguments.get("referenceable")))
                : semanticLayerService.refusalOfNewJoin(main, name, expr);
        if (refusal != null) {
            throw new Refused("Saving this on main would be refused: " + refusal
                    + " Read the tables with GetTableSchema and use the names it shows, or leave nothing.");
        }
    }

    // 출처를 가리지 않는다 — 누가 남겼든 운영자는 같은 카드를 두 번 판정한다. 새 항목은 이름(Eval Case 는 질문)이 정체라, main 에
    // 이미 있으면 [Apply] 가 거절할 것이고 같은 이름을 더하자는 것이 기다리면 내용이 달라도 둘 중 하나만 반영된다. 먼저 온 것이 남는다.
    // 고치기·지우기는 같은 대상에 다른 것을 받는다 — 같은 대상 세기에 더해져 순서를 올린다. 똑같은 것은 세기만 부풀린다.
    private void refuseDuplicate(SuggestionTurn turn, String tool, String place, Map<String, Object> arguments,
                                 List<Suggestion> queue) {
        Set<String> identity = NewItemIdentity.keysOf(tool, arguments);
        if (!identity.isEmpty()) {
            String taken = newItemIdentity.takenOnMain(turn.universeId(), tool, arguments);
            if (taken != null) {
                throw new Refused(taken + " Suggest an edit of it instead, or nothing.");
            }
        }
        String key = place == null ? "" : place.trim().toUpperCase(Locale.ROOT);
        JsonNode args = JsonMappers.DEFAULT.valueToTree(arguments);
        for (Suggestion waiting : queue) {
            // 새 항목은 도구를 가리지 않고 견준다 — Expression·Join·Semantic Context Skill 은 한 이름을 나눠 갖는다.
            if (!identity.isEmpty()) {
                if (!Collections.disjoint(identity, NewItemIdentity.keysOf(waiting.tool(), waiting.arguments()))) {
                    throw new Refused("A Suggestion adding " + (EVAL_CASE_TOOL.equalsIgnoreCase(tool)
                            ? "an Eval Case for the same question" : "'" + place + "'") + " is already waiting ("
                            + waiting.id() + (tool.equalsIgnoreCase(waiting.tool()) ? "" : ", " + waiting.tool())
                            + ") — leave a different one or none.");
                }
                continue;
            }
            if (!tool.equalsIgnoreCase(waiting.tool())) continue;
            if (key.equals(waiting.targetKey()) && args.equals(JsonMappers.DEFAULT.valueToTree(
                    waiting.arguments() == null ? Map.of() : waiting.arguments()))) {
                throw new Refused("An identical Suggestion is already waiting (" + waiting.id()
                        + ") — leave a different one or none.");
            }
        }
    }

    /** 새 Eval Case Suggestion 인가 — 아니면 편집 도구 호출이다. */
    public static boolean isEvalCase(Suggestion s) {
        return s != null && EVAL_CASE_TOOL.equalsIgnoreCase(s.tool());
    }

    public static boolean isEvalCaseEdit(Suggestion s) {
        return s != null && EVAL_CASE_EDIT_TOOL.equalsIgnoreCase(s.tool());
    }

    public static boolean isEvalCaseDelete(Suggestion s) {
        return s != null && EVAL_CASE_DELETE_TOOL.equalsIgnoreCase(s.tool());
    }

    /** MCP 로 온 Suggestion 의 workflowId — trace 가 아니라 MCP session 이다. */
    public static String mcpWorkflowId(String mcpSessionId) {
        return "mcp-" + (mcpSessionId == null ? "unknown" : mcpSessionId);
    }

    /** 이 편집 도구가 대상을 짚는 데 필요한데 비어 있는 인자. 모르는 도구면 null. */
    public static List<String> missingTargets(String tool, Map<String, Object> arguments) {
        String canonical = canonicalTool(tool);
        if (canonical == null) return null;
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        return SUGGESTABLE.get(canonical).stream().filter(k -> blank(args.get(k))).toList();
    }

    static String canonicalTool(String tool) {
        if (tool == null) return null;
        return SUGGESTABLE.keySet().stream().filter(k -> k.equalsIgnoreCase(tool.trim())).findFirst().orElse(null);
    }

    static String placeOf(String tool, Map<String, Object> args) {
        List<String> keys = SUGGESTABLE.get(tool);
        if (keys.get(0).equals("type")) {
            return String.valueOf(args.get("type")).trim() + ":" + String.valueOf(args.get("name")).trim();
        }
        return String.valueOf(args.get(keys.get(0))).trim();
    }

    /** 원 대화 조각 — 질문과, 되물은 것과 그 답. 답의 결과 값은 들이지 않는다. */
    public static List<Line> context(String question, List<QuestionHistory.Answered> answered) {
        List<Line> lines = new ArrayList<>();
        if (question != null && !question.isBlank()) {
            lines.add(new Line(Label.QUESTION, question.trim()));
        }
        if (answered != null) {
            for (QuestionHistory.Answered a : answered) {
                lines.add(new Line(Label.REQUESTION, a.question()));
                lines.add(new Line(Label.ANSWER, a.answer()));
            }
        }
        return lines;
    }

    private static boolean blank(Object v) {
        return v == null || (v instanceof String s && s.isBlank());
    }

    private static String trimmed(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }
}
