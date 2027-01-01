package com.daquv.quviagent.runtime.tool;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.Workspace;
import com.daquv.quviagent.workspace.WorkspaceFileKinds;
import com.daquv.quviagent.workspace.WorkspaceResultTable;
import com.daquv.quviagent.workspace.WorkspaceXlsxWriter;
import lombok.extern.slf4j.Slf4j;

/**
 * SaveResultToFile — 답의 결과 표를 작업 공간 {@code outputs/} 의 파일로 저장한다. 행은 모델을 거치지 않는다: 그 서버의 page
 * 도구({@link ResultTables#isPageTool})로 한 번에 받아 바로 파일로 쓴다.
 *
 * <p>읽기는 {@link ToolGate#read} 로 한다 — 부른 사람의 신원·같은 감사를 지나되 결과 크기 상한({@link ToolGate#call} 의 자르기)이
 * 없다. 잘린 글은 표로 읽을 수 없다.
 */
@Slf4j
public final class SaveResultToFileTool implements ToolHandler {

    public static final String NAME = "SaveResultToFile";
    static final String INQUIRY_PURPOSE_REQUIRED = ResultTableReader.INQUIRY_PURPOSE_REQUIRED;

    private final ToolGate gate;
    private final String pageTool;
    private final Workspace files;
    private final String userId;
    private final String sessionId;
    private final int maxRows;

    /** @param pageTool 붙은 서버의 page 도구 이름({@link ResultTables#pageTool}) */
    public SaveResultToFileTool(ToolGate gate, String pageTool, Workspace files, String userId, String sessionId,
                                int maxRows) {
        this.gate = gate;
        this.pageTool = pageTool;
        this.files = files;
        this.userId = userId;
        this.sessionId = sessionId;
        this.maxRows = maxRows;
    }

    public static ToolDefinition definition() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("workflowId", Map.of("type", "string", "description", "workflowId of the data answer that holds the table"));
        props.put("index", Map.of("type", "integer", "minimum", 0,
                "description", "The index of an entry without error in that answer's sqls"));
        props.put("name", Map.of("type", "string", "pattern", "\\.(csv|xlsx)$",
                "description", "Only the last path segment is used — the file goes directly under outputs/"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("workflowId", "index", "name"));
        schema.put("properties", props);
        return ToolDefinition.builder()
                .name(NAME)
                .description("Saves a result table of a data answer (its workflowId and index) as a .csv or .xlsx under outputs/, overwriting a "
                        + "same-named file; it is attached under the answer when the turn ends. Rows go straight from "
                        + "the data query to the file, masked as in the answer, so a large table needs no transcribing. "
                        + "The header is each column's label (else its name); an .xlsx has one "
                        + "sheet, Result, with all-numeric columns as numbers. Past the deployment's row limit only the "
                        + "first rows are saved, with truncated: true. Returns name, sizeBytes, rows and columns. To read "
                        + "the rows yourself page through the result with the data server's tools; to keep working on the file, use Bash, or WriteFile's "
                        + "template")
                .parameters(schema)
                .build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        Object workflowId = arguments.get("workflowId");
        Object index = arguments.get("index");
        if (!(workflowId instanceof String wf) || wf.isBlank() || !(index instanceof Number n)) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "workflowId and index are required — copy them from the data answer.");
        }
        String name = arguments.get("name") instanceof String s ? SessionWorkspaceService.sanitizeName(s) : "";
        String ext = WorkspaceFileKinds.extensionOf(name);
        if (!"csv".equals(ext) && !"xlsx".equals(ext)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "name needs a .csv or .xlsx extension.");
        }
        WorkspaceResultTable table;
        try {
            table = new ResultTableReader(gate, pageTool, control.workflowId(), maxRows).read(wf, n.intValue());
        } catch (WorkspaceResultTable.Unreadable e) {
            return ToolResponse.error(e.code(), e.getMessage());
        }
        List<String> header = headerOf(table.columns());
        if (header.isEmpty()) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "That result has no columns to save.");
        }
        List<List<Object>> rows = table.rows();
        try {
            byte[] bytes = "csv".equals(ext) ? TextFiles.csv(header, rows)
                    : WorkspaceXlsxWriter.write(List.of(new WorkspaceXlsxWriter.SheetData(
                            "Result", header, rows, numberColumns(header, rows))));
            Workspace.Entry e = files.write(userId, sessionId, name, bytes);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("name", e.name());
            data.put("sizeBytes", e.sizeBytes());
            data.put("rows", rows.size());
            data.put("columns", header);
            if (table.truncated()) {
                data.put("truncated", true);
                data.put("note", "Only the first " + maxRows + " rows were saved — the result has more.");
            } else if (table.sourceCut()) {
                data.put("truncated", true);
                data.put("note", "The database source returned only these leading rows and more follow — tell the "
                        + "user the file is incomplete, and do not total or average its rows as the whole.");
            }
            return ToolResponse.success(data);
        } catch (IllegalArgumentException e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getMessage());
        } catch (IOException | RuntimeException e) {
            log.warn("SaveResultToFile '{}' failed: {}", name, e.toString());
            return ToolResponse.error(ToolResponse.FILE_WRITE_ERROR,
                    "Could not write '" + name + "': " + files.failureReason(e));
        }
    }

    /** 같은 머리가 겹치면 뒤에 번호를 붙인다. */
    private static List<String> headerOf(List<WorkspaceResultTable.Column> columns) {
        List<String> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (WorkspaceResultTable.Column c : columns) {
            String h = c.heading();
            String unique = h;
            for (int n = 2; !seen.add(unique); n++) {
                unique = h + " (" + n + ")";
            }
            out.add(unique);
        }
        return out;
    }

    /** 열의 값이 전부 숫자(또는 빈칸)이면 숫자 셀로 — 글자로 온 코드는 글자로 남아 앞 0 이 지켜진다. */
    private static List<String> numberColumns(List<String> header, List<List<Object>> rows) {
        List<String> out = new ArrayList<>();
        for (int c = 0; c < header.size(); c++) {
            boolean any = false;
            boolean all = true;
            for (List<Object> row : rows) {
                Object v = c < row.size() ? row.get(c) : null;
                if (v == null) {
                    continue;
                }
                any = true;
                if (!(v instanceof Number)) {
                    all = false;
                    break;
                }
            }
            if (any && all) {
                out.add(header.get(c));
            }
        }
        return out;
    }
}
