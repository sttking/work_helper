package com.daquv.quviagent.runtime.tool;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.mcp.McpToolSpec;

/**
 * 시험의 서버가 밝히는 도구 — 이름은 일부러 quvi-data 의 것이 아니다. agent 는 도구를 이름이 아니라 서버가 밝힌 입력·출력 schema 의
 * 모양으로 알아본다.
 */
final class DataToolShapes {

    /** 결과 표의 한 쪽을 내는 도구. */
    static final String PAGE = "PeekRows";
    /** endpoint 의 행을 내는 도구. */
    static final String ROWS = "EndpointRows";
    /** endpoint 목록을 내는 도구. */
    static final String LIST = "EndpointList";

    private DataToolShapes() {
    }

    static List<McpToolSpec> specs(String... names) {
        return Arrays.stream(names).map(DataToolShapes::spec).toList();
    }

    static McpToolSpec spec(String name) {
        return switch (name) {
            case PAGE -> new McpToolSpec(name, "", props("workflowId", "index", "offset", "limit"), null, true,
                    props("workflowId", "index", "columns", "rows", "hasMore"), null);
            case ROWS -> new McpToolSpec(name, "", props("endpointId", "limit"), null, false,
                    props("endpointId", "columns", "rows", "truncated"), null);
            case LIST -> new McpToolSpec(name, "", props(), null, true, props("endpoints"), null);
            default -> new McpToolSpec(name, "", props("question"));
        };
    }

    private static Map<String, Object> props(String... names) {
        Map<String, Object> properties = new LinkedHashMap<>();
        for (String n : names) {
            properties.put(n, Map.of());
        }
        return Map.of("type", "object", "properties", properties);
    }
}
