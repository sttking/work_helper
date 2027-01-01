package com.daquv.quviagent.runtime.tool.apps;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.apps.AppTransfers;
import com.daquv.quviagent.apps.ReportConversions;
import com.daquv.quviagent.areas.AreaSupport;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.words.Words;
import com.daquv.quviagent.workspace.Workspace;

import lombok.extern.slf4j.Slf4j;

/**
 * ImportApp — 이 대화의 작업 공간에 있는 파일(내보낸 앱, 또는 보고서 화면이 내보낸 보고서 파일)을 이 턴을 연 사람의 새 앱으로
 * 가져온다. 판정과 쓰기는 {@link AppTransfers} 가 하고, 이 도구는 파일을 읽어 건네고 확인 카드를 세운다. 카드를 사람이 승인할 때만 쓴다.
 */
@Slf4j
public final class ImportAppTool implements ToolHandler {

    public static final String NAME = "ImportApp";

    private final Workspace files;
    private final String userId;
    private final String sessionId;
    private final AppTransfers transfers;
    private final ToolGate gate;

    /**
     * @param userId  그 턴을 연 계정 — 앱과 Data Endpoint 의 주인이 된다
     */
    public ImportAppTool(Workspace files, String userId, String sessionId, AppTransfers transfers, ToolGate gate) {
        this.files = files;
        this.userId = userId;
        this.sessionId = sessionId;
        this.transfers = transfers;
        this.gate = gate;
    }

    public static ToolDefinition definition() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("file", Map.of("type", "string", "description", "The file's name as ls shows it — a file the "
                + "user attached to this conversation, or one " + ExportAppTool.NAME + " wrote under outputs/"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("file"));
        schema.put("properties", properties);
        return ToolDefinition.builder()
                .name(NAME)
                .description("Imports a file into a new app the user owns: an app written by "
                        + ExportAppTool.NAME + " (here or in another environment), or a report exported as JSON from "
                        + "the report screen, which becomes an app the way a moved report does. Call it only when the "
                        + "user asks to import (bring in, restore) such a file — it puts up one confirmation card "
                        + "naming the app's address, the tools it may call and the Data Endpoints it will make with their SQL, and "
                        + "imports only when the user approves it (CONFIRMATION_REJECTED: they declined, nothing made "
                        + "— do not call again unless they ask). The app is always new and PERSONAL, at the file's "
                        + "address (report-imported for a report) or that address with the first free -2, -3, …; no "
                        + "app is changed or merged. Each query in the file becomes a Data Endpoint of the user's, "
                        + "made with CreateDataEndpoint as written, so each SELECT runs once, as the user; one that "
                        + "changes data is put to the user to approve on its own card, and only a Universe Admin or "
                        + "System Admin can make one. Whole or nothing: if any query fails here or a change is "
                        + "declined, the Data Endpoints already made are deleted and no app is made — the reason names "
                        + "the query, and any endpoint that could not be deleted. Returns appId, name, address, "
                        + "dataEndpoints (from: the file's endpoint id or dataset, endpointId: the new one, write: "
                        + "ACTIVE or PENDING for one that changes data) and leftOut — what the app does not carry; "
                        + "tell the user each")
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
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "No person opened this turn, so no app is imported as theirs.");
        }
        Object name = arguments == null ? null : arguments.get("file");
        if (!(name instanceof String file) || file.isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "file (the file's name as ls shows it) is required");
        }
        byte[] bytes;
        try {
            Optional<Path> path = files.resolve(userId, sessionId, file.strip());
            if (path.isEmpty() || !Files.isRegularFile(path.get())) {
                return ToolResponse.error(ToolResponse.FILE_NOT_FOUND,
                        "'" + file + "' is not in this conversation — take the name from ls.");
            }
            if (Files.size(path.get()) > transfers.maxFileBytes()) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                        "'" + file + "' is larger than " + transfers.maxFileBytes() + " bytes, more than any app holds.");
            }
            bytes = Files.readAllBytes(path.get());
        } catch (IOException e) {
            log.warn("ImportApp could not read '{}': {}", file, e.toString());
            return ToolResponse.error(ToolResponse.FILE_READ_ERROR, "Could not read '" + file + "': "
                    + files.failureReason(e));
        }
        AppTransfers.Plan plan;
        try {
            plan = transfers.planImport(userId, bytes);
        } catch (AppTransfers.Rejected e) {
            return ToolResponse.error(code(e), e.getMessage());
        }
        return gate.confirmThenWrite(control, toolCallId, NAME, card(file.strip(), plan), secrets -> {
            try {
                AppTransfers.Imported imported = transfers.commitImport(userId, plan,
                        ReportConversions.DataSurface.asking(gate, control, toolCallId));
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("appId", imported.appId());
                data.put("name", imported.name());
                data.put("address", imported.address());
                data.put("visibility", "PERSONAL");
                data.put("dataEndpoints", imported.endpoints().stream().map(ImportAppTool::line).toList());
                if (!imported.leftOut().isEmpty()) {
                    data.put("leftOut", imported.leftOut());
                }
                return ToolResponse.success(data);
            } catch (AppTransfers.Rejected e) {
                return ToolResponse.error(code(e), e.getMessage());
            } catch (RuntimeException e) {
                log.warn("ImportApp '{}' stopped: {}", file, e.toString());
                return ToolResponse.error(ToolResponse.INTERNAL_ERROR, "The import stopped on an error. Read "
                        + "ListDataEndpoints for any Data Endpoint it left.");
            }
        });
    }

    private static Map<String, Object> line(AppTransfers.Made made) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("from", made.from());
        out.put("endpointId", made.endpointId());
        if (made.writes()) {
            out.put("write", made.active() ? "ACTIVE" : "PENDING");
        }
        return out;
    }

    // 사람이 읽는 카드 — 무엇이 이 사람의 이름으로 만들어지고 무엇이 이 사람의 권한으로 도는지가 이 확인이 막는 것이다.
    private static ConfirmCard card(String file, AppTransfers.Plan plan) {
        List<String> says = new ArrayList<>();
        says.add(plan.fromReport() ? Words.say("card.app.importReport", "file", file)
                : Words.say("card.app.import", "file", file));
        List<ConfirmCard.Change> rows = new ArrayList<>(List.of(
                AreaSupport.change("app.address", null, "/app/" + plan.address()),
                AreaSupport.change("name", null, plan.name()),
                AreaSupport.change("app.files", null, plan.fileCount()),
                AreaSupport.change("visibility", null, CardValue.code("visibility", "PERSONAL"))));
        if (plan.tools().isEmpty()) {
            says.add(Words.say("card.app.callsNoTools"));
        }
        List<AppTransfers.Endpoint> endpoints = plan.endpoints();
        if (!endpoints.isEmpty()) {
            says.add(Words.say("card.app.makesEndpoints", "count", endpoints.size()));
            long writes = endpoints.stream().filter(AppTransfers.Endpoint::writes).count();
            if (writes > 0) {
                says.add(Words.say("card.app.endpointsWrite", "count", writes));
            }
        }
        if (!plan.leftOut().isEmpty()) {
            says.add(Words.say("card.app.notCarried", "count", plan.leftOut().size()));
        }
        endpoints.forEach(e -> rows.add(AreaSupport.changeNamed(e.question(), e.writes()
                ? Words.say("card.data.newWritingEndpoint", "name", e.question())
                : Words.say("card.data.newEndpoint", "name", e.question()), null, e.sql())));
        return new ConfirmCard(says, rows, null, List.of()).withSections(toolSections(plan.tools()));
    }

    /** 앱이 부를 수 있는 도구 — 없으면 비어 있다. */
    public static List<Entry.Confirmation.Section> toolSections(Map<String, List<String>> tools) {
        return tools.isEmpty() ? List.of() : List.of(new Entry.Confirmation.Section(Words.say("card.section.appTools"),
                tools.entrySet().stream().map(e -> e.getKey() + ": " + String.join(", ", e.getValue())).toList(), null));
    }

    private static String code(AppTransfers.Rejected e) {
        return switch (e.kind()) {
            case INVALID -> ToolResponse.INVALID_ARGUMENT;
            case NOT_FOUND, REFUSED -> ToolResponse.PRECONDITION_NOT_MET;
            case FAILED -> ToolResponse.MCP_TOOL_ERROR;
        };
    }
}
