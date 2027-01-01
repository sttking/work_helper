package com.daquv.quvi.agent.nl2sql.tool;

import java.sql.SQLException;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.RefusedBeforeExecutionException;
import com.daquv.quvi.i18n.PersonSentence;
import com.daquv.quvi.i18n.UiLanguage;
import com.daquv.quvi.service.sql.ExecuteAsRefusedException;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * ExecuteSql 실패 중 <b>DB 에 닿지 못한 것</b> — SQL 을 고쳐서는 풀리지 않으므로 질의 agent 가 재작성을 돌지 않고
 * 턴을 실패로 끝낸다.
 *
 * <p>함정: 이것을 일반 실행 오류({@code INTERNAL_ERROR})로 돌려주면 agent 는 문법을 바꿔 다시 쏘고, DB 연결
 * 실패가 사용자에게 드러나지 않는다.
 */
public final class DbSourceFailure {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    private static final Set<String> CODES = Set.of(
            ToolResponse.DB_CONNECTION_FAILED, ToolResponse.DB_CONNECTION_INACTIVE);

    // SQLSTATE class 08(connection exception)은 SQL 표준이라 vendor 를 가리지 않는다.
    private static final String SQLSTATE_CONNECTION_CLASS = "08";

    private DbSourceFailure() {
    }

    /**
     * 예외가 DB 에 닿지 못한 실패면 tool 응답 code, 아니면 null.
     *
     * @param throwable 래퍼로 감싸여 있어도 된다 — cause chain 전체를 훑는다
     */
    public static String codeOf(Throwable throwable) {
        for (Throwable t = throwable; t != null; t = (t.getCause() == t ? null : t.getCause())) {
            if (t instanceof BusinessException be) {
                if (be.getExceptionMessage() == ExceptionMessage.DB_CONNECTION_INACTIVE) {
                    return ToolResponse.DB_CONNECTION_INACTIVE;
                }
                if (be.getExceptionMessage() == ExceptionMessage.DB_CONNECTION_FAILED) {
                    return ToolResponse.DB_CONNECTION_FAILED;
                }
            }
            if (t instanceof SQLException sql && sql.getSQLState() != null
                    && sql.getSQLState().startsWith(SQLSTATE_CONNECTION_CLASS)) {
                return ToolResponse.DB_CONNECTION_FAILED;
            }
        }
        return null;
    }

    /**
     * DB 가 이 문장을 거절했나 — 그때만 실패에 실제로 돈 본문을 붙여 고칠 재료로 준다. 연결 실패와 보내기 전의 거절(실행 주체
     * 전환·관문)은 아니다: 본문을 붙이면 agent 가 멀쩡한 SQL 을 고친다. ExecuteSql 을 내는 모든 길이 이 판정 하나를 쓴다 — 길마다
     * 따로 가르면 같은 연결의 같은 실패가 agent 마다 다르게 읽힌다.
     *
     * @param error 래퍼로 감싸여 있어도 된다 — cause chain 전체를 훑는다
     */
    public static boolean rejectedByDb(Throwable error) {
        if (codeOf(error) != null) {
            return false;
        }
        for (Throwable t = error; t != null; t = (t.getCause() == t ? null : t.getCause())) {
            // 보내기 전 거절도 원인에 DB 오류를 실을 수 있다(DB 가 전환을 거부한 사유) — 그 SQLException 까지 내려가지 않는다.
            if (t instanceof RefusedBeforeExecutionException) {
                return false;
            }
            if (t instanceof SQLException || (t instanceof BusinessException be
                    && (be.getExceptionMessage() == ExceptionMessage.SQL_EXECUTION_FAILED
                            || be.getExceptionMessage() == ExceptionMessage.PROXY_QUERY_FAILED))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 실행 주체로 전환하지 못해 보내지 않은 실패면 agent 가 읽는 {@link ToolResponse#EXECUTE_AS_REFUSED} 응답, 아니면 null.
     * 사유는 그대로 싣는다 — 운영자가 설정·권한을 고칠 단서다. 실제로 돈 본문은 싣지 않는다.
     *
     * @param throwable 래퍼로 감싸여 있어도 된다 — cause chain 전체를 훑는다
     */
    public static String executeAsRefusedResponse(Throwable throwable) {
        for (Throwable t = throwable; t != null; t = (t.getCause() == t ? null : t.getCause())) {
            if (t instanceof ExecuteAsRefusedException refused) {
                return ToolResponse.error(ToolResponse.EXECUTE_AS_REFUSED, refused.getMessage()
                        + "\n\nNot sent to the DB: this DB Source runs every statement as the person asking"
                        + " (Execute as subject), and switching to them failed. Rewriting the SQL does not change"
                        + " this — tell the person this reason instead of retrying.");
            }
        }
        return null;
    }

    /** ExecuteSql 응답이 이 실패를 돌려준 것이면 그 code, 아니면 null. 읽지 못하는 응답도 null 이다. */
    public static String codeOfResponse(String toolResponse) {
        if (toolResponse == null) {
            return null;
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> response = MAPPER.readValue(toolResponse, Map.class);
            if (ExecuteSqlOutcome.of(response) != ExecuteSqlOutcome.TOOL_ERROR
                    || !(response.get("error") instanceof Map<?, ?> error)) {
                return null;
            }
            return error.get("code") instanceof String c && CODES.contains(c) ? c : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 답 자리에 서는 문구 — ExecuteSql 응답과 응답 SQL 목록의 그 항목 error 도 이 문구를 쓴다. 원문(접속 주소·계정·
     * 드라이버 메시지)은 Trace 의 시도 기록에만 남으므로 여기서는 무엇을 하면 되는지만 말한다. language 가 null 이면 한국어.
     *
     * <p>함정: 응답의 {@code errorCode} 는 이 문장을 알아보는 것({@link #codeOfNotice})으로 붙는다 — 문장은
     * {@link PersonSentence} 에서 두 언어를 함께 고친다.
     */
    public static String notice(String code, UiLanguage language) {
        return (ToolResponse.DB_CONNECTION_INACTIVE.equals(code)
                ? PersonSentence.DB_CONNECTION_INACTIVE : PersonSentence.DB_CONNECTION_FAILED).in(language);
    }

    /** 답이 {@link #notice} 로 쓴 문구면(어느 언어판이든) 그 code, 아니면 null. */
    public static String codeOfNotice(String answer) {
        if (PersonSentence.DB_CONNECTION_FAILED.isAnyOf(answer)) {
            return ToolResponse.DB_CONNECTION_FAILED;
        }
        if (PersonSentence.DB_CONNECTION_INACTIVE.isAnyOf(answer)) {
            return ToolResponse.DB_CONNECTION_INACTIVE;
        }
        return null;
    }
}
