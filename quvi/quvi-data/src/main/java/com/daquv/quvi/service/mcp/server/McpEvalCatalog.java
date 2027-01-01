package com.daquv.quvi.service.mcp.server;

import java.util.List;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 운영자 표면이 켠 배포에서만 내는 Eval 도구의 이름·설명·스키마 — MCP Gateway 의 줄이 도구 bean 없이 이름을 알아야 해서 여기 모은다.
 * 둘 다 run·결과를 남기는 쓰기다.
 *
 * <p>설명의 독자는 handler 를 못 보는 밖의 agent 다. 답하는 agent 가 아니라 Eval 을 모는 쪽이 부르는 도구라는 것과, Gold 가 나가지
 * 않는다는 것을 첫 문장 가까이에 둔다.
 */
public final class McpEvalCatalog {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    public static final String TOOL_START_EVAL_RUN = "StartEvalRun";
    public static final String TOOL_SUBMIT_EVAL_ANSWER = "SubmitEvalAnswer";
    // 한 run 에 고를 수 있는 번호 — 고르지 않으면 전부다.
    static final int MAX_EVAL_CASE_IDS = 5000;
    // 한 답의 SQL — 끝없는 본문을 받지 않을 뿐, 답할 SELECT 하나는 이보다 훨씬 짧다.
    static final int MAX_SQL = 100_000;
    static final int MAX_CONDITION = 200;

    private McpEvalCatalog() {}

    public static List<String> names() {
        return List.of(TOOL_START_EVAL_RUN, TOOL_SUBMIT_EVAL_ANSWER);
    }

    static ObjectNode startEvalRun() {
        ObjectNode input = MAPPER.createObjectNode().put("type", "object");
        ObjectNode props = input.putObject("properties");
        ObjectNode ids = props.putObject("evalCaseIds");
        ids.put("type", "array").put("minItems", 1).put("maxItems", MAX_EVAL_CASE_IDS).put("uniqueItems", true)
                .put("description", "Eval Case numbers on the run's Version (main, or `branch`) to run, as "
                        + "ReadEval shows them. Leave it out to run every case.");
        ids.putObject("items").put("type", "integer").put("minimum", 1);
        ObjectNode split = props.putObject("split");
        split.put("type", "string").put("default", "all")
                .put("description", "Run only the train or only the heldOut cases.");
        split.putArray("enum").add("all").add("train").add("heldOut");
        props.putObject("branch").put("type", "string").put("minLength", 1).put("maxLength", MAX_CONDITION)
                .put("description", "The Branch to run on, by name, as its Versions list shows it. The run is "
                        + "recorded on that Branch's Version as it is now, its Eval Cases are that Branch's, and every "
                        + "answer is judged with that Branch's Semantic Layer. Leave it out, or give main, to run on "
                        + "main. A merged, closed or deleted Branch is refused.");
        props.putObject("model").put("type", "string").put("minLength", 1).put("maxLength", MAX_CONDITION)
                .put("description", "The model the answering agent runs on, as your client names it — recorded "
                        + "with the run so two runs on different models are not read as one change.");
        props.putObject("effort").put("type", "string").put("minLength", 1).put("maxLength", MAX_CONDITION)
                .put("description", "The reasoning effort or thinking level the answering agent runs on, as your "
                        + "client names it.");
        input.put("additionalProperties", false);

        ObjectNode tool = MAPPER.createObjectNode();
        tool.put("name", TOOL_START_EVAL_RUN);
        tool.put("description",
                "Opens an Eval Run — records a new run on this Universe's main Version, or on the Branch named in "
                + "`branch`, and returns the questions of its Eval Cases for an agent to answer; it answers nothing "
                + "itself. Call it once to start the Eval skill's procedure, never from the agent that answers. The "
                + "run reads main unless `branch` names a Branch — never the Branch this connection works on by "
                + "itself — and records the conditions you declare (model, effort) with this client's name and "
                + "version. Returns runId, versionId (the run's Version), branch (its name, main for main), "
                + "connection (path: the data MCP address the answering agents must connect to, with the query to "
                + "add for a Branch; note: the same in a sentence) and cases [{evalCaseId, question, split}] in number "
                + "order: the question only — the Gold and the case's settings stay on the server. An answer given "
                + "through another connection than `connection` reads another Version than the one it is judged "
                + "on. split train means ReadEval later shows the case's verdict, reason and SQL; heldOut means it "
                + "is only counted, never shown. Answer each case with SubmitEvalAnswer. notFound lists evalCaseIds that "
                + "are not Eval Cases on the run's Version; notEligible lists the chosen cases one submitted SQL "
                + "cannot answer (multi-turn, or a question that expects something other than a data answer) with "
                + "the reason — they are left out of the run. Refused when no case is left, when `branch` is not an "
                + "open Branch you can read, or when a case names an Eval Profile that does not exist (nothing is "
                + "recorded then).");
        tool.set("inputSchema", input);
        tool.putObject("annotations").put("readOnlyHint", false).put("destructiveHint", false)
                .put("idempotentHint", false).put("openWorldHint", false);
        return tool;
    }

    static ObjectNode submitEvalAnswer() {
        ObjectNode input = MAPPER.createObjectNode().put("type", "object");
        ObjectNode props = input.putObject("properties");
        props.putObject("runId").put("type", "integer").put("minimum", 1)
                .put("description", "The runId StartEvalRun returned.");
        props.putObject("evalCaseId").put("type", "integer").put("minimum", 1)
                .put("description", "The evalCaseId of one of that run's cases.");
        props.putObject("sql").put("type", "string").put("maxLength", MAX_SQL)
                .put("description", "The one SELECT the answering agent would answer the question with — the SQL "
                        + "it ran with ExecuteSql for its answer, in the names ExecuteSql takes. It runs on its own: "
                        + "an answer made from tables stored with load=true is one statement that defines each "
                        + "loadedTable as a CTE of the same name, its body the SELECT that was stored, followed by "
                        + "the final SELECT; one that reads a stored table it does not define is refused and nothing "
                        + "is recorded. Leave it out or empty when the agent gave no SQL: the case is recorded as failed.");
        props.putObject("inputTokens").put("type", "integer").put("minimum", 0)
                .put("description", "Input tokens the answering agent spent on this case, as your client counts "
                        + "them. Leave it out when unknown.");
        props.putObject("outputTokens").put("type", "integer").put("minimum", 0)
                .put("description", "Output tokens the answering agent spent on this case.");
        props.putObject("elapsedMs").put("type", "integer").put("minimum", 0)
                .put("description", "Milliseconds the answering agent took on this case, from the question to "
                        + "its answer.");
        input.putArray("required").add("runId").add("evalCaseId");
        input.put("additionalProperties", false);

        ObjectNode tool = MAPPER.createObjectNode();
        tool.put("name", TOOL_SUBMIT_EVAL_ANSWER);
        tool.put("description",
                "Submits the answer to one case of an Eval Run and records its verdict — a case takes one answer per "
                + "run, so a second submission is refused and cannot replace the first. The server runs the "
                + "submitted SQL and the case's Gold under the same Access Rules (the case's Eval Profile, else "
                + "yours) and compares the two results deterministically. Call StartEvalRun first; only the person "
                + "who started the run submits, while it is RUNNING. When the last case is answered the run "
                + "completes. Returns evalCaseId, split, verdict (passed, failed, or grain, range, undecidable — these "
                + "three are not failures; a person reviews them) and remaining (cases still unanswered). For a "
                + "train case also reason (why it did not pass; verdictKinds for undecidable), predRows and "
                + "predResult (the first and last rows of the submitted SQL's result, masked as for you); a heldOut "
                + "case returns the verdict only. The Gold SQL and its rows are never returned. Time and tool calls "
                + "are not judged — the server did not watch the answering agent — so inputTokens, outputTokens and "
                + "elapsedMs are recorded as you declare them; one left out is recorded as unknown, not as zero.");
        tool.set("inputSchema", input);
        tool.putObject("annotations").put("readOnlyHint", false).put("destructiveHint", false)
                .put("idempotentHint", false).put("openWorldHint", false);
        return tool;
    }
}
