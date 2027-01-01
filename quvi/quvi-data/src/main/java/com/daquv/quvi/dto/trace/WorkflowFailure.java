package com.daquv.quvi.dto.trace;

import com.daquv.quvi.agent.nl2sql.tool.DbSourceFailure;
import com.daquv.quvi.dto.nl2sql.Nl2sqlResponse;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.exception.agent.EmptyResponseException;
import com.daquv.quvi.exception.agent.OutputLimitException;
import com.daquv.quvi.exception.agent.UserActionRequiredException;
import com.daquv.quvi.i18n.UiLanguage;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * error 로 끝난 turn 의 사유 — 분류와 사용자에게 나간 문구. <b>예외 원문·스택은 담지 않는다</b>(그것은 generation 기록과
 * 로그의 몫이고, 오류 ID 로 잇는다).
 *
 * <p>계약: 분류 문자열은 turn 행에 굳어 남으므로 이름을 바꾸지 않는다 — 바꾸면 옛 행의 분류가 화면에서 코드로 보인다.
 * DB 연결 실패·출력 한도 끊김은 그 code({@code DB_CONNECTION_FAILED}·{@code DB_CONNECTION_INACTIVE}·{@link #LLM_OUTPUT_LIMIT})가
 * 곧 분류다.
 *
 * @param message 사용자 자리에 나간 문구(오류 ID 가 붙어 있을 수 있다)
 * @param errorId 이 실패의 로그 줄을 찾는 키(대개 workflowId). 일반 문구가 아닌 실패에는 없을 수 있다
 */
public record WorkflowFailure(String category, String message, String errorId) {

    public static final String LLM_AUTH = "LLM_AUTH";
    public static final String LLM_RATE_LIMIT = "LLM_RATE_LIMIT";
    public static final String LLM_TIMEOUT = "LLM_TIMEOUT";
    public static final String LLM_CONNECTION = "LLM_CONNECTION";
    public static final String LLM_CONTEXT_OVERFLOW = "LLM_CONTEXT_OVERFLOW";
    public static final String LLM_OUTPUT_LIMIT = OutputLimitException.CODE;
    public static final String LLM_EMPTY_RESPONSE = EmptyResponseException.CODE;
    public static final String LLM_ERROR = "LLM_ERROR";
    public static final String SQL_EXECUTION = "SQL_EXECUTION";
    public static final String USER_ACTION = "USER_ACTION";
    /** Agent 가 실패를 잡아 사람에게 쓴 문장으로 끝냈는데 어느 갈래인지 남지 않은 것(재시도 상한 등). */
    public static final String AGENT_ERROR = "AGENT_ERROR";
    public static final String UNEXPECTED = "UNEXPECTED";

    private static final int MAX_MESSAGE = 500;

    public WorkflowFailure {
        message = message != null && message.length() > MAX_MESSAGE ? message.substring(0, MAX_MESSAGE) : message;
    }

    /**
     * 예외로 끝난 turn. 문구는 사용자 자리에 나가는 것과 같다 — 원문은 일반 문구와 오류 ID 로 바뀐다. language 는 그 turn 의
     * 언어다(null 이면 한국어): 사람이 받은 문장과 같은 언어라야 운영자가 그 사람이 본 문장을 읽는다.
     */
    public static WorkflowFailure of(Throwable cause, String workflowId, UiLanguage language) {
        return new WorkflowFailure(categoryOf(cause), AgentExceptions.userMessage(cause, workflowId, language),
                workflowId);
    }

    /**
     * 실패 응답으로 끝난 turn. 실행기가 예외를 잡아 응답으로 바꿨거나 node 가 예외를 답으로 접으며 분류를 실었으면 그 분류를 쓰고,
     * 분류 없이 답으로 끝난 turn 은 답 문장이 어느 정해진 문구인지로 가른다.
     */
    public static WorkflowFailure of(Nl2sqlResponse response) {
        String category = response.getFailureCategory();
        if (category == null || UNEXPECTED.equals(category)) {
            category = categoryOfAnswer(response);
        }
        return new WorkflowFailure(category, response.getText(), response.getErrorId());
    }

    public static String categoryOf(Throwable cause) {
        String dbCode = DbSourceFailure.codeOf(cause);
        if (dbCode != null) {
            return dbCode;
        }
        for (Throwable t = cause; t != null; t = (t.getCause() == t ? null : t.getCause())) {
            if (t instanceof OutputLimitException) {
                return LLM_OUTPUT_LIMIT;
            }
            if (t instanceof EmptyResponseException) {
                return LLM_EMPTY_RESPONSE;
            }
            if (t instanceof UserActionRequiredException) {
                return USER_ACTION;
            }
            if (t instanceof BusinessException be && (be.getExceptionMessage() == ExceptionMessage.PROXY_QUERY_FAILED
                    || be.getExceptionMessage() == ExceptionMessage.SQL_EXECUTION_FAILED)) {
                return SQL_EXECUTION;
            }
        }
        return UNEXPECTED;
    }

    private static String categoryOfAnswer(Nl2sqlResponse response) {
        if (response.getErrorCode() != null) {
            return response.getErrorCode();
        }
        return response.getErrorId() != null ? UNEXPECTED : AGENT_ERROR;
    }

    /** turn 행에 굳은 사유 — 분류가 없으면 사유가 없는 turn 이다(이 기록 전의 turn 이거나 쓰기가 실패했다). */
    public static WorkflowFailure recordedOn(Workflow workflow) {
        if (workflow == null || workflow.getFailureCategory() == null) {
            return null;
        }
        return new WorkflowFailure(workflow.getFailureCategory(), workflow.getFailureMessage(),
                workflow.getFailureErrorId());
    }

    /** 옛 text_store 기록(JSON). 깨진 기록은 없는 것으로 읽는다 — 화면은 사유 없는 error 로 돌아간다. */
    public static WorkflowFailure parse(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonNode node = JsonMappers.DEFAULT.readTree(json);
            if (!node.hasNonNull("category")) {
                return null;
            }
            return new WorkflowFailure(node.get("category").asText(),
                    node.hasNonNull("message") ? node.get("message").asText() : null,
                    node.hasNonNull("errorId") ? node.get("errorId").asText() : null);
        } catch (Exception e) {
            return null;
        }
    }
}
