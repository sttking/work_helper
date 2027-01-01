package com.daquv.quvi.agent.common.tool;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.entity.NodeType;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * tool-calling node 마다 핸들러가 등록되는 native 도구. node 에 링크돼도 여기 없는 도구는 정의만 실리고
 * 호출이 {@code Unknown tool} 로 끝난다.
 *
 * <p>함정: 핸들러 등록은 이 표를 읽지 않는다 — operator tools factory, {@code ExecuteAgent}(SQL agent·orchestrator)
 * 가 각자 조립한다. 그쪽에 핸들러를 더하거나 빼면 여기도 고친다. SQL agent 를 뺀 것은
 * {@code NodeToolHandlersMatchRegistrationTest} 가 대조한다.
 */
public final class NodeToolHandlers {

    private static final Map<NodeType, Set<ToolName>> HANDLED = new EnumMap<>(NodeType.class);

    static {
        HANDLED.put(NodeType.SQL_AGENT, EnumSet.of(
                ToolName.ASK_USER_QUESTION, ToolName.SKILL, ToolName.GET_TABLE_SCHEMA, ToolName.EXECUTE_SQL,
                ToolName.RETRIEVE_CODE_MAPPING,
                ToolName.SUGGEST_ADD_EXPRESSION, ToolName.SUGGEST_EDIT_EXPRESSION, ToolName.SUGGEST_DELETE_EXPRESSION,
                ToolName.SUGGEST_EDIT_COLUMN, ToolName.SUGGEST_EDIT_TABLE,
                ToolName.SUGGEST_ADD_JOIN, ToolName.SUGGEST_EDIT_JOIN, ToolName.SUGGEST_DELETE_JOIN,
                ToolName.SUGGEST_ADD_CONTEXT, ToolName.SUGGEST_EDIT_CONTEXT, ToolName.SUGGEST_DELETE_CONTEXT,
                ToolName.SUGGEST_ADD_EVAL_CASE));
        HANDLED.put(NodeType.ORCHESTRATOR, EnumSet.noneOf(ToolName.class));
        HANDLED.put(NodeType.QUVI_BOT, EnumSet.of(
                ToolName.SKILL, ToolName.ASK_USER_QUESTION,
                ToolName.ADD_EXPRESSION, ToolName.EDIT_EXPRESSION, ToolName.DELETE_EXPRESSION,
                ToolName.EDIT_COLUMN, ToolName.SET_COLUMN_VISIBILITY, ToolName.EDIT_TABLE,
                ToolName.DELETE_TABLE, ToolName.DELETE_COLUMN,
                ToolName.LIST_COLUMN_LABELS, ToolName.EDIT_COLUMN_LABEL,
                ToolName.LIST_DOCUMENTS, ToolName.EDIT_DOCUMENT,
                ToolName.ADD_JOIN, ToolName.EDIT_JOIN, ToolName.DELETE_JOIN,
                ToolName.IMPORT_TABLES,
                ToolName.LIST_TABLES, ToolName.GET_TABLE_SCHEMA, ToolName.EXECUTE_SQL, ToolName.RETRIEVE_CODE_MAPPING,
                ToolName.EDIT_EVAL, ToolName.GET_LOG, ToolName.GET_WORKFLOW_TRACE, ToolName.LIST_WORKFLOWS,
                ToolName.READ_AUDIT_LOG, ToolName.READ_INQUIRY_PURPOSES,
                ToolName.READ_EVAL, ToolName.SUGGEST_ADD_EVAL_CASE,
                ToolName.SUGGEST_EDIT_EVAL_CASE, ToolName.SUGGEST_DELETE_EVAL_CASE,
                ToolName.LIST_SUGGESTIONS, ToolName.REVIEW_SUGGESTION,
                ToolName.EDIT_ISSUES,
                ToolName.SUBMIT_ANALYSIS_REVIEW,
                ToolName.CREATE_BRANCH, ToolName.READ_ISSUES, ToolName.READ_VERSIONS,
                ToolName.EDIT_VERSIONS,
                ToolName.LIST_CONTEXTS, ToolName.GET_CONTEXT, ToolName.EDIT_CONTEXT,
                ToolName.ADD_CONTEXT, ToolName.DELETE_CONTEXT,
                ToolName.READ_TRAINING, ToolName.EDIT_TRAINING,
                ToolName.LIST_DECODING_RULES, ToolName.EDIT_DECODING_RULES, ToolName.READ_RESOURCES,
                ToolName.EDIT_RESOURCES, ToolName.READ_QU_FEED, ToolName.EDIT_QU_FEED, ToolName.READ_PIPELINES,
                ToolName.EDIT_PIPELINES, ToolName.READ_PROSPECTOR, ToolName.EDIT_PROSPECTOR,
                ToolName.READ_STARTER_QUESTIONS, ToolName.EDIT_STARTER_QUESTIONS,
                ToolName.READ_UNIVERSES, ToolName.EDIT_UNIVERSES,
                ToolName.BASH, ToolName.WRITE_FILE,
                // 정의를 쓸 수 없는 사람에게 편집 도구 자리에 서는 짝 — 배선해 두면 누구에게나 Suggestion 을 남긴다.
                ToolName.SUGGEST_ADD_EXPRESSION, ToolName.SUGGEST_EDIT_EXPRESSION, ToolName.SUGGEST_DELETE_EXPRESSION,
                ToolName.SUGGEST_EDIT_COLUMN, ToolName.SUGGEST_EDIT_TABLE, ToolName.SUGGEST_ADD_JOIN,
                ToolName.SUGGEST_EDIT_JOIN, ToolName.SUGGEST_DELETE_JOIN, ToolName.SUGGEST_ADD_CONTEXT,
                ToolName.SUGGEST_EDIT_CONTEXT, ToolName.SUGGEST_DELETE_CONTEXT));
        // Code Mappings 화면의 수집 기록과 쓰기.
        HANDLED.get(NodeType.QUVI_BOT).addAll(EnumSet.of(ToolName.LIST_CODE_MAPPING_RUNS,
                ToolName.EDIT_CODE_MAPPINGS));
        // 읽기와 Suggest, 그리고 Detection 을 남기는 ReportAnomaly 뿐이다 — 반영하는 도구가 이 node 에 서면 사람의 판정을 건너뛰는
        // 길이 생긴다(ReportAnomaly 는 Detection 하나를 더할 뿐 아무것도 막거나 바꾸지 않는다). Skill 도 본문을 읽기만 한다.
        HANDLED.put(NodeType.PROSPECTOR, EnumSet.of(ToolName.SKILL, ToolName.GET_WORKFLOW_TRACE,
                ToolName.LIST_TABLES, ToolName.GET_TABLE_SCHEMA, ToolName.LIST_CONTEXTS, ToolName.GET_CONTEXT,
                ToolName.SUGGEST_ADD_EXPRESSION, ToolName.SUGGEST_EDIT_EXPRESSION, ToolName.SUGGEST_DELETE_EXPRESSION,
                ToolName.SUGGEST_EDIT_COLUMN, ToolName.SUGGEST_EDIT_TABLE,
                ToolName.SUGGEST_ADD_JOIN, ToolName.SUGGEST_EDIT_JOIN, ToolName.SUGGEST_DELETE_JOIN,
                ToolName.SUGGEST_ADD_CONTEXT, ToolName.SUGGEST_EDIT_CONTEXT, ToolName.SUGGEST_DELETE_CONTEXT,
                ToolName.SUGGEST_ADD_EVAL_CASE, ToolName.REPORT_ANOMALY));
    }

    private NodeToolHandlers() {
    }

    /** tool-calling 이 아닌 node 는 빈 set. */
    public static Set<ToolName> of(NodeType nodeType) {
        Set<ToolName> handled = HANDLED.get(nodeType);
        return handled == null ? Set.of() : Collections.unmodifiableSet(handled);
    }

    /** alias 와 대소문자 차이도 받는다 — 핸들러의 {@code canHandle} 과 같은 판정. MCP 이름은 false. */
    public static boolean handles(NodeType nodeType, String toolName) {
        for (ToolName t : of(nodeType)) {
            if (t.matches(toolName)) {
                return true;
            }
        }
        return false;
    }
}
