package com.daquv.quvi.agent.common.prompt;

import lombok.Getter;

import java.util.Arrays;
import java.util.List;

/**
 * 프롬프트 타입 정의 — runtime 빌더와 관리 API가 공유하는 단일 source.
 *
 * <p>각 entry는 (promptName, description, formatFields)을 담는다. promptName은 DB
 * {@code quvi_prompt.prompt_name}과 매칭되는 자연키({@code quvi_prompt_main} 에도 같은 이름의
 * 컬럼이 있으니 혼동하지 말 것).
 *
 * <p>runtime 빌더는 specific enum value(예: {@link #SQL_AGENT})를 직접 참조하고, 관리 API는
 * {@link #fromPromptName} / {@link #values()}로 enum을 순회한다. DB에 legacy 이름이
 * 남아 있을 수 있으므로 {@code fromPromptName}은 unknown 이름시 null을 반환한다 (caller가
 * description/formatFields 기본값으로 복구).
 */
@Getter
public enum PromptType {

    SCHEMA_LINKING(
        "schema_linking",
        "Select relevant tables",
        List.of("table_list", "user_question", "custom_context")
    ),

    EXPRESSION_LINKING(
        "expression_linking",
        "Judge which Expressions the SQL needs, one answer slot per Expression",
        List.of("expression_list", "user_question")
    ),

    SQL_AGENT(
        "sql_agent",
        "Read semantic layer and iteratively author raw SQL via tool calls",
        List.of("user_input", "user_intent",
                "table_list", "today",
                "table_schema", "custom_context")
    ),

    QUVI_BOT(
        "quvi_bot",
        "Admin orchestrator prompt of the agent that uses the operator tools",
        List.of("today", "custom_context", "not_attached_tools")
    ),

    PROSPECTOR(
        "prospector",
        "Prospector system prompt — reads one finished turn and leaves Suggestions",
        List.of("custom_context")
    ),

    DOCUMENT_INDEXER(
        "document_indexer",
        "Write a document's name and description so an agent can find it by search",
        List.of("document_query", "previous_entry", "document_slice", "document_body")
    ),

    LABEL_REVIEW(
        "label_review",
        "Decide whether a turn's Column Labels are saved for every later question with the same column name",
        List.of("user_question", "sql", "semantic_references", "columns")
    ),

    ANALYSIS_INTENT(
        "analysis_intent",
        "Decide what kind of analysis a finished question asks for, or that it asks for none",
        List.of("user_question", "earlier_questions", "earlier_answer")
    ),

    STARTER_HARVEST(
        "starter_harvest",
        "Rate how worth asking a chat turn's sentence is as a first question on the empty conversation screen, and find its date phrases",
        List.of("sentence", "asked_on", "query_shapes", "examples", "left_out")
    ),

    SQL_BRIEF(
        "sql_brief",
        "Restate in a sentence or two what a statement that is not read-only would do, from its write breakdown",
        List.of("language", "write_breakdown", "sql")
    ),

    SAFE_GUARD(
        "safe_guard",
        "Handle SQL errors",
        List.of("sql_error", "failed_sql_query")
    ),

    CONTEXT_COMPACT(
        "context_compact",
        "General-purpose conversation compaction prompt (structured {analysis, summary})",
        List.of("conversation_text")
    ),

    LABEL(
        "metadata_label",
        "Enrich column metadata with label, role, temporal",
        List.of("user_question", "user_intent", "sql", "column_metadata",
                "data_summary", "previous_labels", "rejected_labels", "semantic_references",
                "custom_context")
    ),

    UTTERANCE_REWRITE(
        "utterance_rewrite",
        "Rewrite a context-dependent utterance into a standalone question",
        List.of("prior_conversation", "current_utterance", "statement_intent")
    ),

    REWRITE_ADVERSARY(
        "rewrite_adversary",
        "List the constraints in a rewritten question that the conversation does not support",
        List.of("prior_conversation", "current_utterance", "rewritten_question", "executed_sql")
    ),

    ORCHESTRATOR(
        "orchestrator",
        "Plan one chat turn through the data server's MCP: ask the data agent or write SQL, make a report, predict an outcome",
        List.of("user_question", "work_plan", "attached_files", "today", "custom_context")
    ),

    SIDE_QUESTION(
        "side_question",
        "Answer one short side question from the conversation so far, with no tools",
        List.of()
    ),

    SETUP_SUGGEST_QUESTIONS(
        "setup_suggest_questions",
        "Suggest the first questions of a new installation from its catalog",
        List.of()
    );

    private final String promptName;
    private final String description;
    private final List<String> formatFields;

    PromptType(String promptName, String description, List<String> formatFields) {
        this.promptName = promptName;
        this.description = description;
        this.formatFields = List.copyOf(formatFields);
    }

    /**
     * 알려진 prompt name → PromptType. 미등록(legacy) 이름은 null 반환.
     * 호출 측은 null일 때 description/formatFields 기본값으로 복구해야 한다.
     */
    public static PromptType fromPromptName(String promptName) {
        return Arrays.stream(values())
            .filter(type -> type.promptName.equals(promptName))
            .findFirst()
            .orElse(null);
    }

    public static boolean isValidPrompt(String promptName) {
        return Arrays.stream(values())
            .anyMatch(type -> type.promptName.equals(promptName));
    }

    public static List<String> getAllPromptNames() {
        return Arrays.stream(values())
            .map(PromptType::getPromptName)
            .toList();
    }
}
