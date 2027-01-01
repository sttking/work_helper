package com.daquv.quvi.service.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.daquv.quvi.service.dbbrowse.AgentSqlService;
import com.daquv.quvi.service.sql.access.AccessDenialGrade;
import com.daquv.quvi.util.JsonMappers;
import lombok.extern.slf4j.Slf4j;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Tool 응답 유틸리티
 * 모든 tool handler가 일관된 JSON 구조를 반환하도록 합니다.
 */
@Slf4j
public class ToolResponse {

    private static final ObjectMapper objectMapper = JsonMappers.DATE_AS_STRING;

    // Error codes
    public static final String MISSING_ARGUMENT = "MISSING_ARGUMENT";
    public static final String INVALID_ARGUMENT = "INVALID_ARGUMENT";
    public static final String FILE_NOT_FOUND = "FILE_NOT_FOUND";
    public static final String PATH_TRAVERSAL = "PATH_TRAVERSAL";
    public static final String FILE_READ_ERROR = "FILE_READ_ERROR";
    public static final String FILE_WRITE_ERROR = "FILE_WRITE_ERROR";
    public static final String OLD_STRING_NOT_FOUND = "OLD_STRING_NOT_FOUND";
    /** HTML 에 끼울 Data Endpoint 가 돌지 않아 파일을 쓰지도 고치지도 않았다. */
    public static final String ENDPOINT_FAILED = "ENDPOINT_FAILED";
    public static final String SQL_EXECUTION_ERROR = "SQL_EXECUTION_ERROR";
    /** 데이터 표면 도구(MakeDataResponse 등)가 오류로 끝났다 — SQL 실행 실패만이 아니라 도구가 거절한 것도 담는다. */
    public static final String DATA_SURFACE_ERROR = "DATA_SURFACE_ERROR";
    /** 데이터 표면의 답을 받지 못했다 — 표면이 거절한 것이 아니라 이쪽에서 연결·응답이 끊겼다. */
    public static final String DATA_SURFACE_UNAVAILABLE = "DATA_SURFACE_UNAVAILABLE";
    public static final String NL2SQL_FAILED = "NL2SQL_FAILED";
    public static final String ANALYSIS_FAILED = "ANALYSIS_FAILED";
    public static final String NOT_CONFIGURED = "NOT_CONFIGURED";
    /** 웹 검색 백엔드가 오류로 답했거나 닿지 못했다 — 같은 질문을 바로 되풀이해도 대개 같다. */
    public static final String WEB_SEARCH_FAILED = "WEB_SEARCH_FAILED";
    /** 외부 MCP 도구 호출이 오류로 끝났다 — 정책이 막은 것이 아니라 도구 실패라 {@link #REFUSAL_CODES} 에 넣지 않는다. */
    public static final String MCP_TOOL_ERROR = "MCP_TOOL_ERROR";
    public static final String TOOL_NOT_AVAILABLE = "TOOL_NOT_AVAILABLE";
    /**
     * Tool Policy 가 이 사람에게 이 tool 을 막았다 — 같은 호출을 되풀이해도 결과가 같다. 핸들러가 호출자의 역할·범위를 재서
     * 거절할 때는 이것이 아니라 {@link #NOT_AUTHORIZED} 다 — 이것을 쓰면 서비스가 403 으로 낸 같은 거절과 code 가 갈리고, 거부로
     * 세어진다.
     */
    public static final String NOT_PERMITTED = "NOT_PERMITTED";
    /** 같은 tool 을 같은 인자로 불러 같은 결과를 받는 일이 상한까지 되풀이돼 실행하지 않았다. */
    public static final String REPEATED_CALL = "REPEATED_CALL";
    /**
     * 도구는 돌았는데 Guardrail 이 그 결과를 돌려주지 않았다 — 같은 호출을 되풀이하면 그 일이 한 번 더 일어난다. 실행 앞에서 막힌
     * 것이 아니라 {@link #REFUSAL_CODES} 에 넣지 않는다.
     */
    public static final String RESULT_WITHHELD = "RESULT_WITHHELD";
    public static final String PRECONDITION_NOT_MET = "PRECONDITION_NOT_MET";
    public static final String AMBIGUOUS_MATCH = "AMBIGUOUS_MATCH";
    public static final String NO_OP_EDIT = "NO_OP_EDIT";
    public static final String PROTECTED_RID = "PROTECTED_RID";
    public static final String LOW_CONFIDENCE = "LOW_CONFIDENCE";
    public static final String RANGE_MISMATCH = "RANGE_MISMATCH";
    public static final String SEMANTIC_TABLE_ERROR = "SEMANTIC_TABLE_ERROR";
    public static final String DUPLICATE_NAME = "DUPLICATE_NAME";
    public static final String INTERNAL_ERROR = "INTERNAL_ERROR";
    /** 질의 대상 DB 에 붙지 못했다 — SQL 을 고쳐서는 풀리지 않는다. */
    public static final String DB_CONNECTION_FAILED = "DB_CONNECTION_FAILED";
    /** 운영자가 내려 둔 DB Source 다 — SQL 을 고쳐서는 풀리지 않는다. */
    public static final String DB_CONNECTION_INACTIVE = "DB_CONNECTION_INACTIVE";
    /** Execute as subject 가 켜진 DB Source 에서 실행 주체로 전환하지 못해 보내지 않았다 — SQL 을 고쳐서는 풀리지 않는다. */
    public static final String EXECUTE_AS_REFUSED = "EXECUTE_AS_REFUSED";
    public static final String ARGS_PARSE_ERROR = "ARGS_PARSE_ERROR";
    /** 외부 계정 DbSource 가 없어 실행되지 않음 — 도구 실패가 아니라 정책 차단이다. */
    public static final String CONSENT_REQUIRED = "CONSENT_REQUIRED";
    /**
     * 대상이 호출자의 범위 밖 — 역할이 모자라거나 남의 Universe 것이다.
     *
     * <p>{@link #REFUSAL_CODES} 에는 넣지 않았다: 그 집합은 "금지된 조작을 모델이 시도했다"를 세는
     * 자리인데, 범위 밖 id 는 모델이 알 수단이 없어(목록·테스트 결과에서 받아 온 좌표다) 시도로
     * 세면 거부 통계가 사고로 부풀어 오른다.
     */
    public static final String NOT_AUTHORIZED = "NOT_AUTHORIZED";

    /**
     * <b>거부</b>인 error code — 모델이 시도했으나 시스템 정책이 막아 실행되지 않은 경우.
     *
     * <p>도구 <i>실패</i>(SQL 오류, MCP Server 오류 등)는 여기 들어가지 않는다: 호출은 일어났고 결과가
     * 나빴을 뿐이다. 인자 파싱 실패도 아니다 — 그건 정책이 막은 게 아니라 모델이 부른 모양이 깨진
     * 것이라, 거부로 세면 "금지가 작동했다"가 우연한 사고로 참이 된다.
     *
     * <p>데이터 조회 도구의 Query Guard 차단·mandatory Access Rule fail-closed 도 실행 앞에서 막힌 것이라 여기 든다. 같은
     * 거부 모양의 compile 실패·Semantic schema 밖 참조는 문장이 깨진 것이라 들지 않는다. 열람 컬럼 제한
     * ({@code access_column_denied})도 들지 않는다 — 실행한 뒤 DB 오류를 번역한 응답이 같은 code 라 응답만으로 가를 수 없다.
     */
    private static final Set<String> REFUSAL_CODES = Set.of(TOOL_NOT_AVAILABLE, CONSENT_REQUIRED, NOT_PERMITTED,
            REPEATED_CALL, AgentSqlService.PREDICTED_TIMEOUT, AgentSqlService.GUARD_RULE_REFUSED,
            AccessDenialGrade.ACCESS_REJECTED);

    /** 이 코드가 정책 차단인가 — "무엇이 거부인가"의 단일 정의. */
    public static boolean isRefusalCode(String code) {
        return code != null && REFUSAL_CODES.contains(code);
    }

    /**
     * 이 응답이 거부면 그 code, 아니면 null. 실패 봉투의 {@code error.code} 와 ExecuteSql 의 거부 본문
     * ({@code {"rejected":{"error":code}}})을 같은 집합으로 본다 — ExecuteSql 은 봉투 없이 거절해, 봉투만 읽으면 정책이 막은
     * 조회가 실행된 호출로 선다.
     */
    public static String refusalCode(String response) {
        String code = errorCode(response);
        if (code == null) {
            code = rejectedCode(response);
        }
        return isRefusalCode(code) ? code : null;
    }

    private static String rejectedCode(String response) {
        if (response == null || !response.contains("\"rejected\"")) {
            return null;
        }
        try {
            JsonNode error = objectMapper.readTree(response).path("rejected").path("error");
            return error.isTextual() ? error.asText() : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 이 응답이 {@link #error}·{@link #batch} 의 실패 봉투인가 — "무엇이 실패인가"의 단일 정의.
     *
     * <p>성공 쪽 글자(`"success":true`)를 찾지 않는다 — GetTableSchema(스키마 JSON 그대로)·Skill(평문)·
     * report Read(파일 본문)처럼 봉투 없이 돌려주는 핸들러가 있어, 성공을 글자로 찾으면 그것들이
     * 전부 실패로 보고된다. 실패 봉투는 전부 이 클래스가 만들고 {@code success} 가 첫 키라
     * 머리글로 판정한다 ({@link #errorWithVerbatim} 은 봉투 뒤에 본문이 붙으므로 contains 가 아니라
     * startsWith 여야 본문 속 우연한 글자에 걸리지 않는다).
     */
    public static boolean isError(String response) {
        return response != null && response.startsWith("{\"success\":false");
    }

    /**
     * 실패 봉투가 말하는 이유 — {@code code: message}. 실패 봉투가 아니면 null, 봉투에 error 가 없으면
     * {@code "tool error"}.
     */
    public static String errorReason(String response) {
        if (!isError(response)) {
            return null;
        }
        try {
            // errorWithVerbatim 은 봉투 뒤에 본문이 붙는다 — readTree 는 첫 값만 읽고 뒤는 보지 않는다.
            JsonNode error = objectMapper.readTree(response).path("error");
            String code = error.path("code").asText("");
            String message = error.path("message").asText("");
            if (code.isEmpty()) {
                return message.isEmpty() ? "tool error" : message;
            }
            return message.isEmpty() ? code : code + ": " + message;
        } catch (Exception e) {
            return "tool error";
        }
    }

    /** 실패 봉투의 {@code error.code}. 실패 봉투가 아니거나 code 가 없으면 null. */
    public static String errorCode(String response) {
        if (!isError(response)) {
            return null;
        }
        try {
            String code = objectMapper.readTree(response).path("error").path("code").asText("");
            return code.isEmpty() ? null : code;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 성공 봉투이지만 실행 전 확인 요구({@code data.confirmRequired})에서 멈춰 아무것도 저장하지 않은 응답인가.
     */
    public static boolean awaitsConfirm(String response) {
        if (response == null || isError(response) || !response.contains("\"confirmRequired\"")) {
            return false;
        }
        try {
            return objectMapper.readTree(response).path("data").path("confirmRequired").asBoolean(false);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 성공 응답
     * @param data Map 또는 typed record. Jackson이 알아서 직렬화.
     * @return {"success":true, "data":{...}}
     */
    public static String success(Object data) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("success", true);
        response.put("data", data);
        return toJson(response);
    }

    /**
     * 에러 응답
     * @return {"success":false, "error":{"code":"...", "message":"..."}}
     */
    public static String error(String code, String message) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("success", false);
        Map<String, Object> errorObj = new LinkedHashMap<>();
        errorObj.put("code", code);
        errorObj.put("message", message);
        response.put("error", errorObj);
        return toJson(response);
    }

    /**
     * 에러 봉투 뒤에 {@code verbatim} 을 JSON 문자열로 감싸지 않고 그대로 잇는다 — 파일 본문처럼 모델이
     * 글자 그대로 옮겨 써야 하는 것용. 감싸면 줄바꿈·따옴표가 {@code \n}·{@code \"} 로 보이고 모델이 그
     * 표기를 다음 호출 인자에 옮겨 쓴다.
     */
    public static String errorWithVerbatim(String code, String message, String verbatim) {
        return followedBy(error(code, message), verbatim);
    }

    /** 응답 뒤에 {@code text} 를 감싸지 않고 잇는다 — 봉투는 앞에 그대로 남아 {@link #isError} 판정이 바뀌지 않는다. */
    public static String followedBy(String response, String text) {
        return response + "\n\n" + text;
    }

    /**
     * 배치 응답 (per-item 상태 포함)
     * @param summary Map 또는 typed record.
     * @param items   per-item 결과 (Map 또는 typed record 리스트).
     * @return {"success":..., "data":{...}, "items":[...]}
     */
    public static String batch(boolean overallSuccess, Object summary, List<?> items) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("success", overallSuccess);
        response.put("data", summary);
        response.put("items", items);
        return toJson(response);
    }

    private static String toJson(Map<String, Object> map) {
        try {
            return objectMapper.writeValueAsString(map);
        } catch (Exception e) {
            log.error("ToolResponse JSON 직렬화 실패", e);
            return "{\"success\":false,\"error\":{\"code\":\"INTERNAL_ERROR\",\"message\":\"JSON serialization failed\"}}";
        }
    }
}
