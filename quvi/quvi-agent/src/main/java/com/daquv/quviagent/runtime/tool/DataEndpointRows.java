package com.daquv.quviagent.runtime.tool;

import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.workspace.WorkspaceHtmlData;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;

/**
 * Data Endpoint 의 지금 행을 그 서버의 행 도구({@link #isRowsTool})로 읽는다 — 기본값으로 부른 payload 그대로이고 가린 값 그대로다.
 * {@code WriteFile} 의 {@code endpoints} 가 이 행을 모델을 거치지 않고 페이지에 끼운다.
 *
 * <p>계약: 한 인스턴스는 한 도구 호출의 것이다. 읽기는 {@link ToolGate#read} 로 부른 사람의 신원·같은 감사를 지나되 결과 크기
 * 상한이 없다 — 잘린 글은 행으로 읽을 수 없다.
 */
@Slf4j
final class DataEndpointRows implements WorkspaceHtmlData.EndpointSource {

    private final ToolGate gate;
    private final String agentWorkflowId;
    private final String rowsTool;
    private final String listTool;
    private Set<String> writing;

    /**
     * @param rowsTool endpoint 의 행을 내는 도구({@link #isRowsTool})
     * @param listTool endpoint 목록을 내는 도구({@link #isListTool}) — 데이터를 바꾸는 endpoint 를 부르기 전에 가려내는 데 쓴다
     */
    DataEndpointRows(ToolGate gate, String agentWorkflowId, String rowsTool, String listTool) {
        this.gate = gate;
        this.agentWorkflowId = agentWorkflowId;
        this.rowsTool = rowsTool;
        this.listTool = listTool;
    }

    /** {@code endpointId} 를 받아 그 endpoint 의 행을 내는 도구인가 — 서버가 밝힌 입력·출력 schema 의 모양으로 정한다. */
    static boolean isRowsTool(McpToolSpec spec) {
        return spec.takes("endpointId") && spec.returns("endpointId", "columns", "rows");
    }

    /** endpoint 목록({@code endpoints[].endpointId})을 내는 도구인가. */
    static boolean isListTool(McpToolSpec spec) {
        // quvi-data 의 catalog 는 인자가 없는 도구에도 "required": [] 를 싣는다 — 빈 목록은 없는 것과 같다.
        Object required = spec.inputSchema().get("required");
        boolean none = required == null || (required instanceof java.util.Collection<?> c && c.isEmpty());
        return spec.returns("endpoints") && none;
    }

    /** 하나라도 데이터를 바꾸는 endpoint 면 아무것도 부르기 전에 던진다 — 앞선 endpoint 만 돌고 파일이 안 쓰이는 일이 없게. */
    void refuseWriters(Iterable<String> endpointIds) {
        for (String id : endpointIds) {
            if (writesData(id)) {
                throw writer(id);
            }
        }
    }

    @Override
    public ObjectNode snapshot(String endpointId, Integer limit) {
        // 데이터를 바꾸는 endpoint 는 부르는 것만으로 부른 사람으로서 그 쓰기를 돌린다 — 파일에 행을 끼우려고 데이터를 바꾸지 않는다.
        if (writesData(endpointId)) {
            throw writer(endpointId);
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("endpointId", endpointId);
        if (limit != null) {
            args.put("limit", limit);
        }
        ToolGate.Read read = gate.read(agentWorkflowId, rowsTool, args);
        if (read instanceof ToolGate.Read.Refused refused) {
            throw failed(endpointId, ToolResponse.ENDPOINT_FAILED, refused.text());
        }
        if (read instanceof ToolGate.Read.Unreachable unreachable) {
            throw failed(endpointId, ToolResponse.MCP_UNAVAILABLE, unreachable.reason());
        }
        if (read instanceof ToolGate.Read.ActionRequired action) {
            // 계정 연결은 다른 도구 호출로 풀리지 않는다 — 루프가 이 코드로 턴을 끝내고 사람에게 안내를 보인다.
            throw new WorkspaceHtmlData.Unrunnable(ToolResponse.USER_ACTION_REQUIRED, action.message());
        }
        JsonNode payload;
        try {
            payload = ResultTableReader.EXACT_READER.readTree(((ToolGate.Read.Done) read).text());
        } catch (IOException e) {
            log.warn("endpoint 행 도구의 답을 읽지 못했다 (endpointId={}): {}", endpointId, e.toString());
            throw failed(endpointId, ToolResponse.MCP_TOOL_ERROR, "The data server's answer was not rows.");
        }
        if (!(payload instanceof ObjectNode object)) {
            throw failed(endpointId, ToolResponse.MCP_TOOL_ERROR, "The data server's answer was not rows.");
        }
        return object;
    }

    private boolean writesData(String endpointId) {
        if (writing == null) {
            writing = writingEndpoints(endpointId);
        }
        return writing.contains(endpointId);
    }

    // 목록을 읽지 못하면 아무것도 부르지 않는다 — 부른 endpoint 가 데이터를 바꾸는 것이면 그 쓰기가 이미 돌고 난 뒤다.
    private Set<String> writingEndpoints(String endpointId) {
        ToolGate.Read read = gate.read(agentWorkflowId, listTool, Map.of());
        if (read instanceof ToolGate.Read.ActionRequired action) {
            throw new WorkspaceHtmlData.Unrunnable(ToolResponse.USER_ACTION_REQUIRED, action.message());
        }
        if (!(read instanceof ToolGate.Read.Done done)) {
            throw unscreened(endpointId, read instanceof ToolGate.Read.Unreachable ? ToolResponse.MCP_UNAVAILABLE
                    : ToolResponse.MCP_TOOL_ERROR);
        }
        JsonNode list;
        try {
            list = ResultTableReader.EXACT_READER.readTree(done.text());
        } catch (IOException e) {
            log.warn("endpoint 목록 도구의 답을 읽지 못했다: {}", e.toString());
            throw unscreened(endpointId, ToolResponse.MCP_TOOL_ERROR);
        }
        if (!list.path("endpoints").isArray()) {
            throw unscreened(endpointId, ToolResponse.MCP_TOOL_ERROR);
        }
        Set<String> out = new HashSet<>();
        for (JsonNode e : list.path("endpoints")) {
            if (e.hasNonNull("write")) {
                out.add(e.path("endpointId").asText());
            }
        }
        return out;
    }

    private static WorkspaceHtmlData.Unrunnable writer(String endpointId) {
        return new WorkspaceHtmlData.Unrunnable(ToolResponse.INVALID_ARGUMENT, "Data Endpoint '" + endpointId
                + "' changes data, so it has no rows to put into a page and the file was not changed.");
    }

    private static WorkspaceHtmlData.Unrunnable unscreened(String endpointId, String code) {
        return failed(endpointId, code,
                "the list of Data Endpoints could not be read, so it could not be told whether it changes data.");
    }

    private static WorkspaceHtmlData.Unrunnable failed(String endpointId, String code, String reason) {
        // endpoint 하나라도 돌지 않으면 쓰지 않는다 — 빈 데이터로 그려진 화면이 "데이터가 없다" 로 읽힌다.
        return new WorkspaceHtmlData.Unrunnable(code,
                "Data Endpoint '" + endpointId + "' did not run, so the file was not changed: " + reason);
    }
}
