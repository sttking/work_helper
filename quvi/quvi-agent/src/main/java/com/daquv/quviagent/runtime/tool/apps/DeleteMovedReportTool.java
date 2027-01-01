package com.daquv.quviagent.runtime.tool.apps;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.apps.ReportMoves;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;

/**
 * DeleteMovedReport — 이 턴을 연 사람의 보고서 가운데 앱으로 옮긴 원본 하나를 지운다. 옮긴 앱이 서 있고 그 사람이 그 앱을 연 뒤에만
 * 부르며, 지우는 것은 데이터 표면의 {@code DeleteMyReport} 다 — 그 서버가 사람에게 묻고, 이 도구는 옮긴 앱이 아직 부르는 Data Endpoint
 * 를 남기라고 늘 함께 보낸다.
 */
public final class DeleteMovedReportTool implements ToolHandler {

    public static final String NAME = "DeleteMovedReport";
    static final String SERVER_TOOL = "DeleteMyReport";

    private final String userId;
    private final ReportMoves moves;
    private final ToolGate gate;

    public DeleteMovedReportTool(String userId, ReportMoves moves, ToolGate gate) {
        this.userId = userId;
        this.moves = moves;
        this.gate = gate;
    }

    public static ToolDefinition definition() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("reportId", Map.of("type", "integer", "minimum", 1, "description",
                "The original report to delete — the id of a report the user already moved to an app (its old "
                        + "address is /report/<id>; `ListMyReports` on the data server lists the user's reports)"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("reportId"));
        schema.put("properties", properties);
        return ToolDefinition.builder()
                .name(NAME)
                .description("Deletes one of the user's original reports that was already moved to an app of theirs, "
                        + "keeping the Data Endpoints that app still calls. Call it only when the user asks to delete or "
                        + "clean up that original report, never on your own — moving reports is the user's own act on "
                        + "their screen, not yours, and the original stays until the user asks. Refused (PRECONDITION_NOT_MET, with the reason) until the "
                        + "report has a converted app that still stands and the user has opened that app at least once. "
                        + "The data server asks the user to confirm before anything is deleted (CONFIRMATION_REJECTED: "
                        + "they declined, nothing deleted). It cannot be undone; the app and its address stay")
                .parameters(schema)
                .build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        if (userId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "No person opened this turn.");
        }
        Object raw = arguments == null ? null : arguments.get("reportId");
        if (!(raw instanceof Number n) || n.longValue() <= 0 || n.doubleValue() != n.longValue()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "reportId must be a report id, a positive integer");
        }
        long reportId = n.longValue();
        String refusal = moves.cleanUpRefusal(userId, reportId);
        if (refusal != null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "The report is not deleted: " + refusal + ".");
        }
        // 옮긴 앱은 보고서 문서에 박힌 쓰기의 Data Endpoint 를 그대로 부른다 — 그것을 남기라는 말은 모델이 아니라 이 도구가 붙인다.
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("id", reportId);
        args.put("keepDataEndpoints", true);
        return gate.call(control, toolCallId, SERVER_TOOL, args);
    }
}
