package com.daquv.quvi.dto.suggestion;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.service.tool.FormerEvalToolNames;
import com.daquv.quvi.service.tool.ToolName;

/**
 * Suggestion 하나 — 답하는 agent 가 남긴, 운영자 agent 의 편집 도구 호출 한 건의 Suggestion. 반영은 운영자가
 * agent 가 그 호출을 Branch 에서 실행하는 것이다. 등록이 아니라 Suggestion 이라 text_store 의 JSON 으로 산다.
 *
 * @param tool      운영자 편집 도구의 이름 — 이 이름의 도구가 반영 때 그대로 불린다
 * @param arguments 그 도구의 인자
 * @param place     Suggestion 이 겨눈 자리(expression·column·table·context 이름). 같은 자리 세기와 목록 표시에 쓴다
 * @param said      근거가 된 사용자의 말 — agent 가 대화에서 옮긴 것
 * @param context   운영자가 판정에 쓰는 원 대화 조각. 사용자가 말한 것만 담고 답의 결과 값은 들이지 않는다
 * @param note      반영하거나 버린 사유
 */
public record Suggestion(
        Source source,
        int index,
        Long universeId,
        String workflowId,
        String userId,
        String tool,
        Map<String, Object> arguments,
        String place,
        String reason,
        String said,
        List<Line> context,
        Status status,
        String note,
        String decidedBy,
        LocalDateTime decidedAt,
        String appliedBranch,
        LocalDateTime createdAt) {

    // 옛 도구 이름·인자 키로 저장된 후보도 지금 이름으로 읽힌다 — 이름이 바뀌어도 대기열의 후보는 그대로 반영된다.
    public Suggestion {
        tool = FormerEvalToolNames.current(tool);
        arguments = FormerEvalToolNames.currentArguments(arguments);
    }

    /**
     * 누가 남겼나 — 답하던 agent 가 그 turn 안에서, MCP 로 부른 agent 의 Suggest 도구가, Prospector 가 turn 이 끝난
     * 뒤에, 또는 정의를 쓸 수 없는 사람과 대화하던 agent 가. text_store 의 fieldName 이기도 하다 — 30자를 넘기지 말 것.
     * {@code MCP} 는 카드를 그릴 화면이 없는 channel 이라 큐로 온다. 그 workflowId 는 trace 가 아니라 MCP session 이다.
     */
    public enum Source { SQL_AGENT, MCP, PROSPECTOR, QUVI_BOT }

    public enum Status { PENDING, APPLIED, DISMISSED }

    /** 반영되면 무엇이 바뀌나 — 도구 이름에서 유도하고 저장하지 않는다. */
    public enum Kind { EVAL_CASE, SEMANTIC_LAYER, CONTEXT }

    /** 반영되면 어떻게 바뀌나 — 새로 둔다, 고친다, 지운다. 도구 이름에서 유도하고 저장하지 않는다. */
    public enum Action { ADD, EDIT, DELETE }

    private static final Set<String> EVAL_CASE_TOOLS = Set.of(ToolName.SUGGEST_ADD_EVAL_CASE.wire().toUpperCase(Locale.ROOT),
            ToolName.SUGGEST_EDIT_EVAL_CASE.wire().toUpperCase(Locale.ROOT), ToolName.SUGGEST_DELETE_EVAL_CASE.wire().toUpperCase(Locale.ROOT));

    private static final Set<String> CONTEXT_TOOLS = Set.of(ToolName.ADD_CONTEXT.wire().toUpperCase(Locale.ROOT),
            ToolName.EDIT_CONTEXT.wire().toUpperCase(Locale.ROOT), ToolName.DELETE_CONTEXT.wire().toUpperCase(Locale.ROOT));

    public Kind kind() {
        return kindOf(tool);
    }

    public Action action() {
        return actionOf(tool);
    }

    /** 편집 도구(또는 Suggest...EvalCase) 이름이 반영되면 바꾸는 것. */
    public static Kind kindOf(String tool) {
        String t = tool == null ? "" : tool.trim().toUpperCase(Locale.ROOT);
        if (EVAL_CASE_TOOLS.contains(t)) return Kind.EVAL_CASE;
        return CONTEXT_TOOLS.contains(t) ? Kind.CONTEXT : Kind.SEMANTIC_LAYER;
    }

    /** 도구 이름의 동사 — {@code AddExpression}·{@code SuggestDeleteEvalCase} 처럼 Add·Delete 가 아니면 고치는 것이다. */
    public static Action actionOf(String tool) {
        String t = tool == null ? "" : tool.trim().toUpperCase(Locale.ROOT);
        if (t.startsWith("SUGGEST")) t = t.substring("SUGGEST".length());
        if (t.startsWith("ADD")) return Action.ADD;
        if (t.startsWith("DELETE")) return Action.DELETE;
        return Action.EDIT;
    }

    /** 원 대화의 한 줄. {@code label} 은 화면이 번역하는 코드다. */
    public record Line(Label label, String text) {}

    public enum Label { QUESTION, REQUESTION, ANSWER }

    /**
     * 같은 자리를 겨눈 후보끼리 묶는 열쇠. 문장이 아니라 자리라 결정적이다 — 문장이 비슷한지 가르는 일은 기계가
     * 하지 않는다. 도구가 달라도 같은 자리면 같은 열쇠다(설명을 고치자는 것과 지우자는 것이 한 자리에서 만난다).
     */
    public String targetKey() {
        return place == null ? "" : place.trim().toUpperCase(Locale.ROOT);
    }

    /** 반영 번호 — 목록·도구가 후보 하나를 짚는 값. */
    public String id() {
        return workflowId + ":" + source + ":" + index;
    }

    /** 아직 판정되지 않은 새 후보 — 번호는 저장소가 붙인다({@link #withIndex}). */
    public static Suggestion pending(Source source, Long universeId, String workflowId, String userId, String tool,
                                     Map<String, Object> arguments, String place, String reason, String said,
                                     List<Line> context) {
        return new Suggestion(source, 0, universeId, workflowId, userId, tool, arguments, place, reason, said, context,
                Status.PENDING, null, null, null, null, LocalDateTime.now());
    }

    public Suggestion withIndex(int newIndex) {
        return new Suggestion(source, newIndex, universeId, workflowId, userId, tool, arguments, place, reason, said,
                context, status, note, decidedBy, decidedAt, appliedBranch, createdAt);
    }

    public Suggestion resolved(Status to, String by, LocalDateTime at, String why, String branch) {
        return new Suggestion(source, index, universeId, workflowId, userId, tool, arguments, place, reason,
                said, context, to, why, by, at, branch, createdAt);
    }
}
