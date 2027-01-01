package com.daquv.quvi.service.mcp.server;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import com.daquv.quvi.agent.common.tool.ToolCallGate;
import com.daquv.quvi.agent.tool.EvalResultShape;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.entity.EvalSplit;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import com.daquv.quvi.service.eval.AgentDrivenEvalRunService;
import com.daquv.quvi.service.eval.EvalComparisonJudge;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import static com.daquv.quvi.service.mcp.server.McpEvalCatalog.TOOL_START_EVAL_RUN;
import static com.daquv.quvi.service.mcp.server.McpEvalCatalog.TOOL_SUBMIT_EVAL_ANSWER;

/**
 * 운영자 표면의 Eval 도구 — 밖의 agent 가 Eval skill 대로 스스로 시험을 돌 때 부른다. 서버는 질문을 내주고 낸 SQL 을 Gold 와
 * 결정적으로 채점해 기록할 뿐, 답하지 않는다. 부른 사람의 Universe 의 지금 main, 또는 run 을 열 때 고른 Branch 에서 돌고,
 * Curator 역할이어야 부른다. Gold 와 held-out 케이스의 판정 근거는 어느 응답에도 싣지 않는다.
 *
 * <p>LLM 을 부르지 않으므로 LLM 없이 도는 배포도 낸다.
 */
@Service
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
public class McpEvalToolService {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final Set<String> START_ARGS = Set.of("evalCaseIds", "split", "model", "effort", "branch");
    private static final Set<String> SUBMIT_ARGS = Set.of("runId", "evalCaseId", "sql", "inputTokens", "outputTokens",
            "elapsedMs");

    private final AgentDrivenEvalRunService evalRuns;
    private final EvalRunService evalRunService;
    private final ToolCallGate surfaceGate;
    private final SettingService settingService;
    private final AuditLogService auditLogService;
    private final McpBranchRead branchRead;

    public McpEvalToolService(AgentDrivenEvalRunService evalRuns, EvalRunService evalRunService,
                              ToolPolicyService toolPolicyService, SettingService settingService,
                              AuditLogService auditLogService, McpBranchRead branchRead) {
        this.evalRuns = evalRuns;
        this.evalRunService = evalRunService;
        this.surfaceGate = toolPolicyService.forSurface(McpSurface.BOT.getServerName());
        this.settingService = settingService;
        this.auditLogService = auditLogService;
        this.branchRead = branchRead;
    }

    public boolean offers(String name) {
        return name != null && McpEvalCatalog.names().contains(name);
    }

    /** Curator 역할이 아니거나 Tool Policy 가 막은 사람에게는 목록에서도 뺀다. */
    public ArrayNode listTools(String userId, Set<QuviRole> roles) {
        ArrayNode listed = MAPPER.createArrayNode();
        if (!curator(roles)) {
            return listed;
        }
        if (surfaceGate.check(userId, TOOL_START_EVAL_RUN).allowed()) {
            listed.add(McpEvalCatalog.startEvalRun());
        }
        if (surfaceGate.check(userId, TOOL_SUBMIT_EVAL_ANSWER).allowed()) {
            listed.add(McpEvalCatalog.submitEvalAnswer());
        }
        return listed;
    }

    /**
     * Guardrail 안에서 부른다. 거절이든 성공이든 부른 사람의 Audit Log 줄을 한 줄 남긴다 — 예상 못 한 실패는 던져
     * {@link McpToolCalls#contained} 울타리가 남긴다.
     */
    public JsonNode callTool(McpSession session, Set<QuviRole> roles, String name, Map<String, Object> arguments) {
        String userId = session.getUserId();
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        if (!offers(name)) {
            return error("tool '" + name + "' is not available");
        }
        ToolCallGate.Decision decision = surfaceGate.check(userId, name);
        if (!decision.allowed()) {
            record(userId, name, args, false, decision.reason());
            return error(decision.message());
        }
        if (!curator(roles)) {
            return refuse(userId, name, args, "Your role cannot run an Eval: it needs a role that may run Eval Cases "
                    + "(an Auditor reads results with ReadEval).");
        }
        String undeclared = undeclared(name, args);
        if (undeclared != null) {
            return refuse(userId, name, args, undeclared);
        }
        if (session.getUniverseId() == null) {
            return refuse(userId, name, args, "This account stands in no Universe, so there are no Eval Cases to run.");
        }
        String universeChange = McpToolSupport.universeChange(session, settingService);
        if (universeChange != null) {
            record(userId, name, args, false, universeChange);
            return error(McpToolSupport.UNIVERSE_CHANGED_TEXT);
        }
        // 결과 표는 사람의 화면과 같은 관리 화면 묶음의 판정으로 가린다 — 이 표면의 결과는 client 가 어디에 남길지 모른다.
        return MaskingViewer.within(McpServerToolService.CONSOLE_TOOL_SCOPE, () -> TOOL_START_EVAL_RUN.equals(name)
                ? start(session, roles, args) : submit(session, args));
    }

    private JsonNode start(McpSession session, Set<QuviRole> roles, Map<String, Object> args) {
        String userId = session.getUserId();
        String name = TOOL_START_EVAL_RUN;
        List<Integer> evalCaseIds = null;
        if (args.containsKey("evalCaseIds")) {
            if (!(args.get("evalCaseIds") instanceof List<?> given) || given.isEmpty()
                    || given.size() > McpEvalCatalog.MAX_EVAL_CASE_IDS
                    || given.stream().anyMatch(i -> !(i instanceof Number n) || n.intValue() < 1)) {
                return refuse(userId, name, args, "'evalCaseIds' is a non-empty array of at most "
                        + McpEvalCatalog.MAX_EVAL_CASE_IDS + " Eval Case numbers (1 or more)");
            }
            evalCaseIds = given.stream().map(i -> ((Number) i).intValue()).toList();
        }
        AgentDrivenEvalRunService.SplitFilter split;
        Object givenSplit = args.get("split");
        if (givenSplit == null || "all".equals(givenSplit)) {
            split = AgentDrivenEvalRunService.SplitFilter.ALL;
        } else if ("train".equals(givenSplit)) {
            split = AgentDrivenEvalRunService.SplitFilter.TRAIN;
        } else if ("heldOut".equals(givenSplit)) {
            split = AgentDrivenEvalRunService.SplitFilter.HELD_OUT;
        } else {
            return refuse(userId, name, args, "'split' is one of all, train, heldOut");
        }
        String model;
        String effort;
        String branch;
        try {
            model = condition(args, "model");
            effort = condition(args, "effort");
            branch = condition(args, "branch");
        } catch (IllegalArgumentException e) {
            return refuse(userId, name, args, e.getMessage());
        }
        // 답하는 agent 의 데이터 연결이 읽는 그 Branch — 같은 판정으로 풀어야 run 의 Version 과 답한 Version 이 같다.
        McpBranchRead.Resolution read = branchRead.resolve(branch, session.getUniverseId(), roles);
        if (read.refusal() != null) {
            return refuse(userId, name, args, read.refusal());
        }
        McpBranchRead.Pin pin = read.pin();
        String versionName = pin == null ? LayerVersion.MAIN_BRANCH_NAME : pin.name();
        McpSession.ClientInfo client = session.getClientInfo();
        AgentDrivenEvalRunService.Started started;
        try {
            started = evalRuns.start(userId, session.getUniverseId(), pin == null ? null : pin.versionId(),
                    versionName, evalCaseIds, split, new AgentDrivenEvalRunService.Client(client == null ? null : client.name(),
                            client == null ? null : client.version(), model, effort));
        } catch (AgentDrivenEvalRunService.Refused e) {
            return refuse(userId, name, args, e.getMessage());
        }
        record(userId, name, args, true, null);
        ObjectNode data = MAPPER.createObjectNode();
        data.put("runId", started.runId());
        data.put("versionId", started.versionId());
        data.put("branch", versionName);
        data.set("connection", connectionOf(pin));
        ArrayNode cases = data.putArray("cases");
        for (AgentDrivenEvalRunService.Case c : started.cases()) {
            cases.addObject().put("evalCaseId", c.evalCaseId()).put("question", c.question()).put("split", c.split().wire());
        }
        if (!started.notFound().isEmpty()) {
            started.notFound().forEach(data.putArray("notFound")::add);
        }
        if (!started.notEligible().isEmpty()) {
            ArrayNode notEligible = data.putArray("notEligible");
            started.notEligible().forEach(n -> notEligible.addObject().put("evalCaseId", n.evalCaseId())
                    .put("reason", n.reason()));
        }
        return done(data);
    }

    private JsonNode submit(McpSession session, Map<String, Object> args) {
        String userId = session.getUserId();
        String name = TOOL_SUBMIT_EVAL_ANSWER;
        Long runId;
        Integer evalCaseId;
        Long inputTokens;
        Long outputTokens;
        Long elapsedMs;
        try {
            runId = count(args, "runId", true, 1);
            Long no = count(args, "evalCaseId", true, 1);
            evalCaseId = no.intValue();
            inputTokens = count(args, "inputTokens", false, 0);
            outputTokens = count(args, "outputTokens", false, 0);
            elapsedMs = count(args, "elapsedMs", false, 0);
        } catch (IllegalArgumentException e) {
            return refuse(userId, name, args, e.getMessage());
        }
        Object sql = args.get("sql");
        if (sql != null && !(sql instanceof String text && text.length() <= McpEvalCatalog.MAX_SQL)) {
            return refuse(userId, name, args, "'sql' is one SQL statement of at most " + McpEvalCatalog.MAX_SQL
                    + " characters");
        }
        AgentDrivenEvalRunService.Submitted submitted;
        try {
            submitted = evalRuns.submit(userId, session.getUniverseId(), runId, evalCaseId, (String) sql, inputTokens,
                    outputTokens, elapsedMs);
        } catch (AgentDrivenEvalRunService.Refused e) {
            return refuse(userId, name, args, e.getMessage());
        }
        record(userId, name, args, true, null);
        EvalRunResultDto result = submitted.resultId() == null ? null
                : evalRunService.getResultsByIds(List.of(submitted.resultId()), EvalRunService.ResultLoad.PREVIEW)
                        .stream().findFirst().orElse(null);
        ObjectNode data = MAPPER.createObjectNode();
        data.put("runId", runId);
        data.put("evalCaseId", submitted.evalCaseId());
        data.put("split", submitted.split().wire());
        String status = result == null ? EvalResultShape.NOT_JUDGED : EvalResultShape.statusOf(result);
        data.put("verdict", status);
        // held-out 은 판정만 — 사유·SQL·행은 그 케이스에 맞춰 고치는 재료가 되어 held-out 이 재는 것을 무너뜨린다.
        if (submitted.split() == EvalSplit.TRAIN && result != null) {
            putTrainDetail(data, status, result);
        }
        data.put("remaining", submitted.remaining());
        data.put("runCompleted", submitted.finished());
        return done(data);
    }

    // 답하는 agent 가 붙을 데이터 연결 — 주소의 앞부분은 배포마다 달라(web_quvi 를 거치는가) 경로와 붙일 질의만 준다.
    private static ObjectNode connectionOf(McpBranchRead.Pin pin) {
        ObjectNode connection = MAPPER.createObjectNode();
        if (pin == null) {
            connection.put("path", McpServer.ENDPOINT_DATA);
            connection.put("note", "Connect every answering agent to this deployment's data MCP endpoint — the address "
                    + "ending in " + McpServer.ENDPOINT_DATA + " — as it is, without `branch`: it reads main, the "
                    + "Version this run judges on.");
            return connection;
        }
        String query = "?" + McpBranchRead.PARAM + "=" + URLEncoder.encode(pin.name(), StandardCharsets.UTF_8);
        connection.put("path", McpServer.ENDPOINT_DATA + query);
        connection.put("note", "Connect every answering agent to this deployment's data MCP endpoint — the address "
                + "ending in " + McpServer.ENDPOINT_DATA + " — with `" + query + "` added, so that it reads Branch '"
                + pin.name() + "', the Version this run judges on. A connection without it reads main, and its "
                + "answers would still be judged against Branch '" + pin.name() + "'. That connection only reads: it "
                + "offers ListTables, GetTableSchema, RetrieveCodeMapping, ExecuteSql and MakeDataResponse, and "
                + "writes nothing.");
        return connection;
    }

    // ReadEval 의 케이스 상세와 같은 말로 — 다만 Gold 쪽 칸(goldSql·goldRows·goldResult)은 싣지 않는다.
    private static void putTrainDetail(ObjectNode data, String status, EvalRunResultDto result) {
        if (EvalResultShape.PASSED.equals(status)) {
            return;
        }
        String reason = reasonOf(result);
        if (reason != null) {
            data.put("reason", reason);
        }
        if (EvalResultShape.UNDECIDABLE.equals(status)) {
            EvalResultShape.kindsOf(result.getVerdictDetail()).forEach(data.putArray("verdictKinds")::add);
        }
        if (EvalResultShape.GRAIN.equals(status) || EvalResultShape.RANGE.equals(status)
                || EvalResultShape.UNDECIDABLE.equals(status)) {
            data.put("verdictDetail", result.getVerdictDetail());
        }
        data.put("predRows", result.getPredResultPreview() == null ? 0 : result.getPredResultPreview().getTotalRows());
        if (result.getPredResultPreview() != null) {
            data.set("predResult", MAPPER.valueToTree(result.getPredResultPreview()));
        }
    }

    // Gold 가 돌지 못한 사유는 Gold 문장·스키마를 되풀이한다 — agent 에게는 그 사실만 준다.
    private static String reasonOf(EvalRunResultDto result) {
        String reason = firstNonBlank(result.getResultFailReasonText(), result.getErrorMessage());
        if (reason != null && reason.startsWith(EvalComparisonJudge.GOLD_FAILED_PREFIX)) {
            return "The Gold of this case did not run, so the answer was not judged; a person fixes the case.";
        }
        return reason;
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v;
        }
        return null;
    }

    private static String condition(Map<String, Object> args, String field) {
        Object v = args.get(field);
        if (v == null) return null;
        if (!(v instanceof String s) || s.isBlank() || s.length() > McpEvalCatalog.MAX_CONDITION) {
            throw new IllegalArgumentException("'" + field + "' is a non-blank string of at most "
                    + McpEvalCatalog.MAX_CONDITION + " characters");
        }
        return s.strip();
    }

    private static Long count(Map<String, Object> args, String field, boolean required, long min) {
        Object v = args.get(field);
        if (v == null) {
            if (required) throw new IllegalArgumentException("'" + field + "' is required");
            return null;
        }
        if (!(v instanceof Number n) || n.doubleValue() != Math.floor(n.doubleValue()) || n.longValue() < min) {
            throw new IllegalArgumentException("'" + field + "' is an integer of " + min + " or more");
        }
        return n.longValue();
    }

    // Eval Case 를 재는 문 — 사다리를 펼쳐 읽어야 Maintainer 가 Editor 의 일에서 막히지 않는다.
    private static boolean curator(Set<QuviRole> roles) {
        return roles != null && !Collections.disjoint(QuviRole.expand(roles), QuviRole.CURATORS);
    }

    private static String undeclared(String name, Map<String, Object> args) {
        Set<String> declared = TOOL_START_EVAL_RUN.equals(name) ? START_ARGS : SUBMIT_ARGS;
        for (String key : args.keySet()) {
            if (!declared.contains(key)) {
                return "'" + key + "' is not an argument of " + name + "; it takes " + String.join(", ",
                        declared.stream().sorted().toList());
            }
        }
        return null;
    }

    private JsonNode refuse(String userId, String name, Map<String, Object> args, String reason) {
        record(userId, name, args, false, reason);
        return error(reason);
    }

    // SQL·질문은 줄에 싣지 않는다 — 고객의 값을 담는다. 좌표와 수만 남긴다.
    private void record(String userId, String name, Map<String, Object> args, boolean allowed, String reason) {
        List<String> parts = new ArrayList<>();
        if (args.get("evalCaseIds") instanceof List<?> list) {
            parts.add("evalCaseIds=" + list.size());
        }
        if (args.get("split") != null) {
            parts.add("split=" + args.get("split"));
        }
        if (args.get("branch") instanceof String branch) {
            parts.add("branch=" + branch);
        }
        if (args.get("runId") != null) {
            parts.add("runId=" + args.get("runId"));
        }
        if (args.get("evalCaseId") != null) {
            parts.add("evalCaseId=" + args.get("evalCaseId"));
        }
        if (args.get("sql") instanceof String sql) {
            parts.add("sqlChars=" + sql.length());
        }
        auditLogService.recordAs(userId, "tool." + name, McpSurface.BOT.getServerName(), allowed, reason,
                parts.isEmpty() ? null : String.join(", ", parts));
    }

    private static JsonNode done(ObjectNode data) {
        ObjectNode result = MAPPER.createObjectNode();
        // 구조를 못 읽는 client 를 위해 같은 값을 글로도 싣는다(MCP 의 structuredContent 관례).
        result.putArray("content").addObject().put("type", "text").put("text", McpToolSupport.serialize(MAPPER, data));
        result.set("structuredContent", data);
        result.put("isError", false);
        return result;
    }

    private static JsonNode error(String text) {
        return McpToolSupport.toolResult(MAPPER, text, true);
    }
}
