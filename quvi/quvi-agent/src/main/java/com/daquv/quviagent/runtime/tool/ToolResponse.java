package com.daquv.quviagent.runtime.tool;

import java.util.LinkedHashMap;
import java.util.Map;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 도구가 모델에게 돌려주는 실패 봉투 — {@code {"success":false,"error":{"code","message"}}}.
 *
 * <p>함정: 실패 판정은 머리글({@code {"success":false})로 한다. 성공 응답은 봉투가 없어도 되므로(MCP 서버가 준 글 그대로)
 * 성공 쪽 글자를 찾으면 안 된다 — 이 클래스만 {@code success} 를 첫 키로 낸다.
 */
public final class ToolResponse {

    public static final String TOOL_NOT_AVAILABLE = "TOOL_NOT_AVAILABLE";
    public static final String ARGS_PARSE_ERROR = "ARGS_PARSE_ERROR";
    public static final String MCP_TOOL_ERROR = "MCP_TOOL_ERROR";
    public static final String MCP_UNAVAILABLE = "MCP_UNAVAILABLE";
    public static final String INTERNAL_ERROR = "INTERNAL_ERROR";
    public static final String INTERRUPTED = "INTERRUPTED";
    public static final String MISSING_ARGUMENT = "MISSING_ARGUMENT";
    public static final String INVALID_ARGUMENT = "INVALID_ARGUMENT";
    public static final String NOT_CONFIGURED = "NOT_CONFIGURED";
    public static final String PRECONDITION_NOT_MET = "PRECONDITION_NOT_MET";
    /** 그 사람의 역할로 읽을 수 없다 — quvi-data 의 같은 이름 코드다. */
    public static final String NOT_AUTHORIZED = "NOT_AUTHORIZED";
    /** 바꿀 것이 없는 편집 — 쓰지 않았다. quvi-data 의 같은 이름 코드다. */
    public static final String NO_OP_EDIT = "NO_OP_EDIT";
    public static final String FILE_NOT_FOUND = "FILE_NOT_FOUND";
    public static final String FILE_READ_ERROR = "FILE_READ_ERROR";
    public static final String FILE_WRITE_ERROR = "FILE_WRITE_ERROR";
    public static final String BUDGET_EXHAUSTED = "BUDGET_EXHAUSTED";
    public static final String SUBAGENT_LIMIT = "SUBAGENT_LIMIT";
    public static final String SUBAGENT_FAILED = "SUBAGENT_FAILED";
    public static final String CONFIRMATION_REJECTED = "CONFIRMATION_REJECTED";
    public static final String CONFIRMATION_EXPIRED = "CONFIRMATION_EXPIRED";
    public static final String CONFIRMATION_UNSUPPORTED = "CONFIRMATION_UNSUPPORTED";
    public static final String STOPPED_BY_PERSON = "STOPPED_BY_PERSON";
    public static final String TOOL_TIMEOUT = "TOOL_TIMEOUT";
    public static final String RESULT_UNKNOWN = "RESULT_UNKNOWN";
    public static final String WEB_SEARCH_FAILED = "WEB_SEARCH_FAILED";
    /** 페이지를 받지 못했다 — 닿지 못함·HTTP 오류·읽을 수 없는 응답. */
    public static final String WEB_FETCH_FAILED = "WEB_FETCH_FAILED";
    /** 주소가 공개 웹의 것이 아니라(사내망·loopback·클라우드 metadata) 붙지 않았다. */
    public static final String ADDRESS_NOT_PUBLIC = "ADDRESS_NOT_PUBLIC";
    /** Data Endpoint 가 돌지 않아 WriteFile 이 파일을 쓰지 않았다. */
    public static final String ENDPOINT_FAILED = "ENDPOINT_FAILED";
    /** 같은 호출 반복 상한이 실행하지 않고 거절한 호출. */
    public static final String REPEATED_CALL = "REPEATED_CALL";
    /**
     * 사람이 해야 할 일(계정 연결)을 기다리는 도구 — 어떤 후속 호출로도 풀리지 않아 루프가 {@code message} 를 답으로 턴을 끝낸다.
     * 도구 결과로 모델에게 돌려주면 모델이 안내를 버리고 답을 지어낸다.
     */
    public static final String USER_ACTION_REQUIRED = "USER_ACTION_REQUIRED";
    /** quvi 가 조회 목적이 없어 받지 않은 질문·실행 — 사람이 목적을 고르기 전에는 어떤 호출로도 풀리지 않는다. */
    public static final String INQUIRY_PURPOSE_REQUIRED = "INQUIRY_PURPOSE_REQUIRED";

    private static final String FAILURE_HEAD = "{\"success\":false";

    private ToolResponse() {
    }

    public static String error(String code, String message) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", code);
        error.put("message", message == null ? "" : message);
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("success", false);
        envelope.put("error", error);
        try {
            return JsonMappers.DEFAULT.writeValueAsString(envelope);
        } catch (JsonProcessingException e) {
            return FAILURE_HEAD + ",\"error\":{\"code\":\"" + INTERNAL_ERROR + "\",\"message\":\"\"}}";
        }
    }

    /** 응답 뒤에 {@code text} 를 감싸지 않고 잇는다 — 봉투는 앞에 그대로 남아 {@link #isError} 판정이 바뀌지 않는다. */
    public static String followedBy(String response, String text) {
        return response + "\n\n" + text;
    }

    /** 실패 봉투의 {@code error.message}. 봉투가 아니거나 읽지 못하면 null. */
    public static String errorMessage(String response) {
        if (!isError(response)) {
            return null;
        }
        try {
            JsonNode message = JsonMappers.DEFAULT.readTree(response).path("error").path("message");
            return message.isTextual() ? message.asText() : null;
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    /** 성공 봉투 — {@code {"success":true,"data":…}}. */
    public static String success(Object data) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("success", true);
        envelope.put("data", data);
        try {
            return JsonMappers.DATE_AS_STRING.writeValueAsString(envelope);
        } catch (JsonProcessingException e) {
            return error(INTERNAL_ERROR, "The result could not be serialized.");
        }
    }

    /** 실패 봉투의 {@code error.code}. 봉투가 아니거나 읽지 못하면 {@code UNKNOWN}. */
    public static String codeOf(String response) {
        String code = errorCode(response);
        return code == null || code.isBlank() ? "UNKNOWN" : code;
    }

    public static boolean isError(String response) {
        return response != null && response.startsWith(FAILURE_HEAD);
    }

    /** 실패 봉투의 {@code error.code}. 봉투가 아니거나 code 를 읽을 수 없으면 null. */
    public static String errorCode(String response) {
        if (!isError(response)) {
            return null;
        }
        try {
            JsonNode code = JsonMappers.DEFAULT.readTree(response).path("error").path("code");
            return code.isTextual() ? code.asText() : null;
        } catch (JsonProcessingException e) {
            return null;
        }
    }
}
