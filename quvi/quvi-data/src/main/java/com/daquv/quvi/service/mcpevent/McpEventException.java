package com.daquv.quvi.service.mcpevent;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Getter;

/** {@code events/*} 의 JSON-RPC 오류 — 코드는 Events 확장이 정한 것이다. */
@Getter
public class McpEventException extends RuntimeException {

    public static final int INVALID_PARAMS = -32602;
    public static final int INTERNAL_ERROR = -32603;
    public static final int NOT_FOUND = -32023;
    public static final int FORBIDDEN = -32024;
    public static final int RESOURCE_EXHAUSTED = -32025;
    public static final int UNSUPPORTED = -32026;
    public static final int CALLBACK_ENDPOINT_ERROR = -32027;

    private final int code;
    private final transient JsonNode data;

    public McpEventException(int code, String message, JsonNode data) {
        super(message);
        this.code = code;
        this.data = data;
    }
}
