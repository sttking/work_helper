package com.daquv.quvi.agent.common.tool;

import com.daquv.quvi.service.tool.BranchWriteTarget;
import com.daquv.quvi.service.tool.ToolName;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Branch 에 쓰는 도구 — main 위에서 시작한 대화는 이 도구를 처음 부르는 순간 fork 한다. 읽기만 하는 대화는 Branch 를 만들지
 * 않는다.
 */
public final class BranchWriteTools {

    /** Semantic Layer·context 를 쓰는 도구. 어느 표면에서 불러도 쓴다. */
    public static final Set<ToolName> WRITES = EnumSet.of(
            ToolName.ADD_EXPRESSION, ToolName.EDIT_EXPRESSION, ToolName.DELETE_EXPRESSION,
            ToolName.EDIT_COLUMN, ToolName.SET_COLUMN_VISIBILITY, ToolName.EDIT_TABLE,
            ToolName.DELETE_TABLE, ToolName.DELETE_COLUMN,
            ToolName.ADD_JOIN, ToolName.EDIT_JOIN, ToolName.DELETE_JOIN,
            ToolName.EDIT_CONTEXT, ToolName.ADD_CONTEXT, ToolName.DELETE_CONTEXT,
            ToolName.EDIT_DOCUMENT,
            // Semantic Layer label 은 Branch 에, Column Label 저장소 행은 즉시 — 핸들러가 confirm 을 받고서만 쓴다.
            ToolName.EDIT_COLUMN_LABEL);

    /**
     * 콘솔 대화 화면에서만 Branch 에 쓰는 도구 — Training Example·Decoding Rule·Code Mapping 은 Version 의 값이다
     * (DN-I16·DR-I1·CM-I1).
     * {@link #WRITES} 와 따로 두는 까닭: 그 목록은 MCP BOT 표면이 밖의 client 에게 내놓는 계약이기도 하다(MSF-C2).
     */
    public static final Set<ToolName> CONSOLE_WRITES = EnumSet.of(
            ToolName.EDIT_DECODING_RULES,
            // Training Example 은 Version 의 값이다. Training Run 과 Decision Head 는 Universe 의 행이라 그 op 는 Branch 에 쓰지 않는다.
            ToolName.EDIT_TRAINING,
            // 정의와 직접 입력 값은 바로, JSON 가져오기는 카드로 Branch 에 쓴다. 지금 수집은 함께 쓰는 수집 값이라 Branch 에 쓰지
            // 않는다 — 그래서 핸들러가 op 를 보고 Branch 를 요구한다(HANDLER_GATED).
            ToolName.EDIT_CODE_MAPPINGS);

    /**
     * Branch 에 쓰는 도구 중 쓸 자리를 핸들러가 알아본 뒤에야 Branch 를 요구하는 도구 — dispatcher 가 앞서 거절하거나 fork 하지
     * 않는다. 핸들러는 Branch 에 쓰기 직전 {@link BranchWriteTarget} 을 스스로 부른다.
     */
    private static final Set<ToolName> HANDLER_GATED = EnumSet.of(ToolName.EDIT_COLUMN_LABEL,
            // Version 의 설정만 Branch 에 쓴다 — Universe 와 배포의 값은 main 위에서도 카드가 선다.
            ToolName.EDIT_RESOURCES, ToolName.EDIT_QU_FEED, ToolName.EDIT_PIPELINES, ToolName.EDIT_PROSPECTOR,
            ToolName.EDIT_STARTER_QUESTIONS,
            // 없는 이름이면 아무것도 쓰지 않는다 — 찾기 전에 fork 하면 main pin 의 MCP 표면에 쓰이지 않은 Branch 가 남는다.
            ToolName.EDIT_CONTEXT, ToolName.DELETE_CONTEXT,
            // Code Mapping 의 지금 수집과 폴더는 main 위에서도 카드가 선다 — 나머지 op 만 Branch 를 요구한다.
            ToolName.EDIT_CODE_MAPPINGS,
            // Document 항목과 Document Query 의 등록·수정·거두기는 Branch 에, 지금 Index(op indexQuery)는 active main 의 관측이다.
            ToolName.EDIT_DOCUMENT,
            // Column Profile 수집(op)은 Version 밖의 관측이라 main 위에서도 카드가 선다 — 규칙을 고칠 때만 Branch 를 마련한다.
            ToolName.EDIT_DECODING_RULES,
            // Training Run 과 Decision Head 는 Universe 의 행이라 main 위에서도 돈다 — Training Example 과 판정 방식만 Branch 를 요구한다.
            ToolName.EDIT_TRAINING,
            // 들이기만 대화의 Branch 에 쓴다 — 표를 고르지 않은 db 는 목록만 읽는다.
            ToolName.IMPORT_TABLES,
            // Eval Case 파일 반입(op import)만 Branch 에 쓴다 — Eval Run 을 돌리고 멈추고 지우는 op 는 Universe 의 행이다.
            ToolName.EDIT_EVAL);

    /**
     * 화면이 있는 대화에서 카드를 세우는 도구 — 도구는 쓰지 않지만 사람이 카드를 누르면 그 대화의 Branch 에 쓰고, main 이면
     * 그 반영이 거절된다. 화면이 없는 표면(MCP)에서는 카드 대신 안내를 돌려줘 아무것도 쓰지 않는다.
     */
    public static final Set<ToolName> CARD_WRITES = EnumSet.of(
            ToolName.SUGGEST_ADD_EVAL_CASE, ToolName.SUGGEST_EDIT_EVAL_CASE, ToolName.SUGGEST_DELETE_EVAL_CASE,
            ToolName.REVIEW_SUGGESTION,
            // 답 고르기와 판정 방식은 Version 의 값이다. head 를 두고 지우는 카드는 Version 밖이다(OPS_OUTSIDE_BRANCH).
            ToolName.EDIT_TRAINING,
            ToolName.EDIT_RESOURCES, ToolName.EDIT_QU_FEED, ToolName.EDIT_PIPELINES, ToolName.EDIT_PROSPECTOR,
            ToolName.EDIT_STARTER_QUESTIONS,
            // DB·DDL 에서 Semantic Table 여럿을 대화의 Branch 에 들인다(HANDLER_GATED — 목록은 쓰지 않는다).
            ToolName.IMPORT_TABLES,
            // Code Mapping JSON 가져오기(op import)는 Branch 의 정의와 직접 입력 값을 쓴다. 지금 수집은 함께 쓰는 수집 값이라 Branch 에
            // 쓰지 않는다.
            ToolName.EDIT_CODE_MAPPINGS,
            // Eval Case 파일 반입(op import)은 Branch 의 Eval Case 를 쓴다(HANDLER_GATED).
            ToolName.EDIT_EVAL);

    // 위 목록의 도구 가운데 op 로 Branch 밖의 것만 바꾸는 것 — Training Run 과 Decision Head 는 Universe 의 행이다(DN-I8). 그 도구의
    // 핸들러가 Branch 를 요구하는 op 의 여집합이다.
    private static final Map<ToolName, Set<String>> OPS_OUTSIDE_BRANCH = Map.of(
            ToolName.EDIT_TRAINING, Set.of("startRun", "applyRun", "deleteHead"));

    /**
     * 그 화면의 설정 영역을 {@code area} 인자로 받는 화면 도구 — area 를 단 호출은 영역의 길이라 Branch 를 쓰는지는 영역이 정한다
     * (Version 의 값인 영역만 카드를 세우기 전에 스스로 Branch 를 마련한다). SettingBundle 의 hosted 쌍과 같은 이름이다.
     */
    public static final Set<ToolName> AREA_HOSTS = Collections.unmodifiableSet(EnumSet.of(ToolName.LIST_CONTEXTS,
            ToolName.EDIT_CONTEXT, ToolName.READ_VERSIONS, ToolName.EDIT_VERSIONS, ToolName.READ_EVAL,
            ToolName.EDIT_EVAL, ToolName.LIST_TABLES, ToolName.EDIT_TABLE));

    private BranchWriteTools() {}

    public static boolean writes(String toolName) {
        return ToolName.of(toolName).map(t -> WRITES.contains(t) || CONSOLE_WRITES.contains(t)).orElse(false);
    }

    /** {@link #writes(String)} 에서 Branch 밖의 것만 바꾸는 op 를 뺀 것 — 이 호출이 실제로 Branch 에 쓸 수 있는가. */
    public static boolean writes(String toolName, Map<String, Object> arguments) {
        return writes(toolName) && !opOutsideBranch(toolName, arguments);
    }

    /** 이 호출의 op 가 Branch 밖의 것만 바꾸는가 — 이름으로는 Branch 에 쓰는 도구라도 그 op 는 쓰지 않는다. */
    public static boolean opOutsideBranch(String toolName, Map<String, Object> arguments) {
        if (onArea(toolName, arguments)) {
            return true;
        }
        Set<String> ops = ToolName.of(toolName).map(OPS_OUTSIDE_BRANCH::get).orElse(null);
        Object op = arguments == null ? null : arguments.get("op");
        return ops != null && op instanceof String s && ops.stream().anyMatch(s.strip()::equalsIgnoreCase);
    }

    /**
     * 쓸 자리를 핸들러가 알아본 뒤에야 Branch 를 요구하는 도구인가 — 이름으로는 {@link #writes} 가 아니어도(설정 카드, Eval Case
     * 파일 반입) 핸들러가 Branch 에 쓰는 카드를 세우기 직전 {@link BranchWriteTarget#beforeBranchWrite} 를 부를 수 있다.
     */
    public static boolean handlerGated(String toolName) {
        return ToolName.of(toolName).map(HANDLER_GATED::contains).orElse(false);
    }

    /** dispatcher 가 도구를 넘기기 전에 Branch 를 마련해야 하는가 — 핸들러가 스스로 정하는 도구는 아니다. */
    public static boolean needsBranchBeforeDispatch(String toolName) {
        return ToolName.of(toolName).map(t -> writesWithCards(toolName) && !HANDLER_GATED.contains(t)).orElse(false);
    }

    /** {@link #needsBranchBeforeDispatch(String)} 에서 화면 도구의 영역 호출과 카드 없이 읽기만 하는 호출을 뺀 것. */
    public static boolean needsBranchBeforeDispatch(String toolName, Map<String, Object> arguments) {
        return needsBranchBeforeDispatch(toolName) && !onArea(toolName, arguments) && !previews(toolName, arguments);
    }

    // ReviewSuggestion 의 preview 는 카드를 세우지 않고 읽기만 한다 — main 위에서 Branch 를 요구하지도 fork 하지도 않는다.
    private static boolean previews(String toolName, Map<String, Object> arguments) {
        return ToolName.REVIEW_SUGGESTION.matches(toolName) && arguments != null
                && arguments.get("preview") instanceof String s && !s.isBlank();
    }

    /** 화면 도구가 받은 이 호출이 그 화면의 설정 영역으로 가는가({@link #AREA_HOSTS}). */
    public static boolean onArea(String toolName, Map<String, Object> arguments) {
        return arguments != null && arguments.get("area") instanceof String s && !s.isBlank()
                && ToolName.of(toolName).filter(AREA_HOSTS::contains).isPresent();
    }

    public static boolean writesWithCards(String toolName) {
        return ToolName.of(toolName).map(t -> WRITES.contains(t) || CONSOLE_WRITES.contains(t)
                || CARD_WRITES.contains(t)).orElse(false);
    }
}
