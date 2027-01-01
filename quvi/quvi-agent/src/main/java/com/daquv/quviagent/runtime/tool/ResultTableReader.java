package com.daquv.quviagent.runtime.tool;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.workspace.WorkspaceResultTable;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import lombok.extern.slf4j.Slf4j;

/**
 * 답의 결과 표 하나를 그 서버의 page 도구({@link ResultTables#isPageTool})로 읽는다 — 값은 밖의 orchestrator 가 같은 도구로 받는 가린 값
 * 그대로이고, 원본을 읽는 다른 길은 없다. {@code SaveResultToFile} 과 {@code WriteFile} 의 {@code placements} 가 같이 쓴다.
 *
 * <p>계약: 한 인스턴스는 한 도구 호출의 것이다 — 읽기는 {@link ToolGate#read} 로 부른 사람의 신원·같은 감사를 지나되 결과 크기
 * 상한이 없다(잘린 글은 표로 읽을 수 없다).
 */
@Slf4j
final class ResultTableReader implements WorkspaceResultTable.Source {

    /** quvi-data 가 조회 목적을 고르지 않은 내려받기를 거절할 때 {@code structuredContent.errorCode} 에 다는 값. */
    static final String INQUIRY_PURPOSE_REQUIRED = ToolResponse.INQUIRY_PURPOSE_REQUIRED;

    // page 도구는 DECIMAL 칸을 자릿수·scale 그대로 적는다 — double 로 읽으면 17자리 넘는 값이 반올림되고 300.00 이
    // 300.0 이 된다.
    static final ObjectReader EXACT_READER = JsonMappers.DEFAULT.reader()
            .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .with(JsonNodeFactory.withExactBigDecimals(true));

    private final ToolGate gate;
    private final String pageTool;
    private final String agentWorkflowId;
    private final int maxRows;

    ResultTableReader(ToolGate gate, String pageTool, String agentWorkflowId, int maxRows) {
        this.gate = gate;
        this.pageTool = pageTool;
        this.agentWorkflowId = agentWorkflowId;
        this.maxRows = maxRows;
    }

    @Override
    public WorkspaceResultTable read(String workflowId, int index) {
        // 한 번 부른다 — 쪽을 이어 붙이면 쪽마다 문장이 DB 에서 다시 돌아 파일의 행이 여러 시점의 것이 된다. 상한보다 한 행 더 받아
        // 끊겼는지를 안다. 도구가 밝힌 인자만 싣는다.
        if (pageTool == null) {
            throw new WorkspaceResultTable.Unreadable(ToolResponse.PRECONDITION_NOT_MET,
                    "No attached server reads result tables.");
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("workflowId", workflowId);
        args.put("index", index);
        args.put("limit", (int) Math.min(Integer.MAX_VALUE, (long) maxRows + 1));
        ToolGate.Read read = gate.read(agentWorkflowId, pageTool, args);
        if (read instanceof ToolGate.Read.Refused refused) {
            // 조회 목적을 골라야 하는 거절은 틀린 좌표와 갈라 그대로 전한다 — 모델이 사람에게 목적을 고르라고 말하게.
            if (INQUIRY_PURPOSE_REQUIRED.equals(refused.errorCode())) {
                throw new WorkspaceResultTable.Unreadable(ToolResponse.PRECONDITION_NOT_MET, refused.text());
            }
            throw new WorkspaceResultTable.Unreadable(ToolResponse.FILE_NOT_FOUND, refused.text()
                    + " — take workflowId and index from a data answer of this conversation.");
        }
        if (read instanceof ToolGate.Read.Unreachable unreachable) {
            throw new WorkspaceResultTable.Unreadable(ToolResponse.MCP_UNAVAILABLE, unreachable.reason());
        }
        if (read instanceof ToolGate.Read.ActionRequired action) {
            // 계정 연결은 다른 도구 호출로 풀리지 않는다 — 루프가 이 코드로 턴을 끝내고 사람에게 안내를 보인다(SearchWeb 과 같다).
            throw new WorkspaceResultTable.Unreadable(ToolResponse.USER_ACTION_REQUIRED, action.message());
        }
        JsonNode page;
        try {
            page = EXACT_READER.readTree(((ToolGate.Read.Done) read).text());
        } catch (IOException e) {
            log.warn("page 도구의 답을 읽지 못했다 (workflowId={}, index={}): {}", workflowId, index, e.toString());
            throw new WorkspaceResultTable.Unreadable(ToolResponse.MCP_TOOL_ERROR, "The data server's answer was not a table.");
        }
        List<WorkspaceResultTable.Column> columns = new ArrayList<>();
        for (JsonNode c : page.path("columns")) {
            columns.add(c.isTextual() ? new WorkspaceResultTable.Column(c.asText(), "")
                    : new WorkspaceResultTable.Column(c.path("name").asText(""), c.path("label").asText("")));
        }
        List<List<Object>> rows = new ArrayList<>();
        boolean truncated = false;
        for (JsonNode r : page.path("rows")) {
            if (rows.size() >= maxRows) {
                truncated = true;
                break;
            }
            List<Object> row = new ArrayList<>(r.size());
            r.forEach(cell -> row.add(valueOf(cell)));
            rows.add(row);
        }
        // 상한보다 적게 왔어도 소스가 앞 행만 줬으면 hasMore 가 선다 — 행 수로는 모른다.
        boolean sourceCut = !truncated && page.path("hasMore").asBoolean(false);
        return new WorkspaceResultTable(columns, rows, truncated, sourceCut);
    }

    private static Object valueOf(JsonNode cell) {
        if (cell == null || cell.isNull()) {
            return null;
        }
        if (cell.isNumber()) {
            return cell.decimalValue();
        }
        if (cell.isBoolean()) {
            return cell.booleanValue();
        }
        return cell.asText();
    }
}
