package com.daquv.quvi.exception.agent;

import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.i18n.PersonSentence;
import com.daquv.quvi.i18n.UiLanguage;
import org.slf4j.MDC;

public final class AgentExceptions {

    /** 오류 frame 이 일반 실패를 알리는 code — 문장과 따로 "일반 실패"라는 사실을 알린다. */
    public static final String UNEXPECTED_FAILURE_CODE = "UNEXPECTED_FAILURE";

    // 운영자 화면은 영어 하나다 — 고객 화면만 그 turn 의 언어를 따른다(CancelMessages 와 같은 갈래).
    private static final String OPERATOR_UNEXPECTED_FAILURE =
            "Something went wrong. Look up this error ID in the trace for the cause.";
    // 고객 문구(OutputLimitException.notice)와 같은 사고지만 운영자는 설정을 고칠 수 있으므로 그 설정 이름까지 말한다.
    private static final String OPERATOR_OUTPUT_LIMIT =
            "The model hit its output limit before it finished the answer. Narrow the question, or check the model's "
                    + "Max tokens and Effort (or Thinking budget) settings.";
    private static final String OPERATOR_OUTPUT_LIMIT_TOOLS_OFF =
            "The model hit its output limit while writing its final answer after tools were turned off. Narrow the "
                    + "question, or check the model's Max tokens and Effort (or Thinking budget) settings.";

    private AgentExceptions() {
    }

    /** 요청 밖(소켓 thread)에서 오류 문구와 로그 줄을 잇는 ID 를 새로 만든다. */
    public static String newReferenceId() {
        return UUID.randomUUID().toString();
    }

    /**
     * 지금 thread 의 실패를 운영자가 찾는 키 — workflowId(모든 로그 줄과 trace 의 키), 없으면 요청 ID. 요청 밖이면 null.
     */
    public static String currentReferenceId() {
        String workflowId = MDC.get("workflowId");
        if (workflowId != null && !workflowId.isBlank()) {
            return workflowId;
        }
        String requestId = MDC.get("requestId");
        return requestId != null && !requestId.isBlank() ? requestId : null;
    }

    /**
     * 실패한 실행이 사용자 자리(답변·응답 본문)에 내보낼 문구. 사람이 읽으라고 만든 문구 — 사용자 행동 요구,
     * 4xx 거절 — 는 그대로 쓰고, 출력 한도 끊김({@link OutputLimitException})은
     * 그 사고의 문구를, 그 밖에는 예외 원문 대신 일반 문구와 오류 ID 를 준다.
     *
     * <p><b>why</b>: 원문은 DB driver·provider 의 문구라 테이블·컬럼 이름, SQL 오류, upstream 응답을 싣는다.
     * 화면에서는 지우고 운영자 자리에만 둔다 — 원문을 trace·로그에 남기는 것은 호출자의 몫이다
     * ({@link #rootMessage}).
     *
     * @param referenceId 운영자가 trace·로그를 찾는 키(대개 workflowId). null 이면 ID 없이 낸다
     * @param language    그 turn 의 언어. null 이면 한국어
     */
    public static String userMessage(Throwable throwable, String referenceId, UiLanguage language) {
        String written = writtenForUser(throwable);
        if (written != null) {
            return written;
        }
        return OutputLimitException.find(throwable) != null ? OutputLimitException.notice(language)
                : unexpectedFailure(referenceId, language);
    }

    /**
     * 한국어판 — 사람의 언어를 싣지 않는 관리 화면·배경 작업의 실패 문장이 쓴다. turn 의 문장에는 쓰지 않는다: 그 turn 의 사람이
     * 영어를 골랐어도 한국어로 나간다.
     */
    public static String userMessage(Throwable throwable, String referenceId) {
        return userMessage(throwable, referenceId, null);
    }

    /**
     * {@link #userMessage} 의 운영자 화면판(콘솔 대화 화면·TUI) — 거르는 규칙은 같고 문구만 영어다.
     */
    public static String operatorMessage(Throwable throwable, String referenceId) {
        String written = writtenForUser(throwable);
        if (written != null) {
            return written;
        }
        OutputLimitException outputLimit = OutputLimitException.find(throwable);
        if (outputLimit != null) {
            return outputLimit.toolsOff() ? OPERATOR_OUTPUT_LIMIT_TOOLS_OFF : OPERATOR_OUTPUT_LIMIT;
        }
        return referenceId == null || referenceId.isBlank() ? OPERATOR_UNEXPECTED_FAILURE
                : OPERATOR_UNEXPECTED_FAILURE + " (error ID: " + referenceId + ")";
    }

    /** {@link #userMessage} 가 실패의 문구를 그대로 내는가 — 아니면 원문 대신 일반 문구다. */
    public static boolean isWrittenForUser(Throwable throwable) {
        return writtenForUser(throwable) != null;
    }

    /**
     * 원문밖에 없는 실패를 대신하는 일반 문구 — referenceId 가 null 이면 ID 없이 낸다. language 가 null 이면 한국어.
     *
     * <p>함정: 이 문장이 모든 호출자(chat 화면·MCP·API)가 읽는 문장이다 — chat 화면도 다시 쓰지 않고 그대로 낸다. 문장 앞부분을
     * 바꾸면 {@link #isUnexpectedFailure} 가 함께 바뀌어, 응답의 {@code errorId}·오류 frame 의 {@code code} 가 그 문장을 따라간다.
     */
    public static String unexpectedFailure(String referenceId, UiLanguage language) {
        return withReference(PersonSentence.UNEXPECTED_FAILURE.in(language), referenceId, language);
    }

    /** {@link #unexpectedFailure} 의 질의 agent 상한 종료판 — 같은 일반 실패로 다룬다({@link #isUnexpectedFailure}). */
    public static String queryFailure(String referenceId, UiLanguage language) {
        return withReference(PersonSentence.QUERY_FAILURE.in(language), referenceId, language);
    }

    /**
     * 문구가 {@link #unexpectedFailure}·{@link #queryFailure} 로 대신 쓴 것인가 — 어느 언어판이든. 응답이 "일반 실패"를 문장과
     * 따로 알리는 데 쓴다({@link #UNEXPECTED_FAILURE_CODE}).
     */
    public static boolean isUnexpectedFailure(String answer) {
        return PersonSentence.UNEXPECTED_FAILURE.startsAnyOf(answer)
                || PersonSentence.QUERY_FAILURE.startsAnyOf(answer);
    }

    private static String writtenForUser(Throwable throwable) {
        for (Throwable t = throwable; t != null; t = (t.getCause() == t ? null : t.getCause())) {
            if (t instanceof UserActionRequiredException && t.getMessage() != null) {
                return t.getMessage();
            }
            // 4xx 는 요청을 거절하며 사용자에게 쓴 말이다. 5xx 의 message 는 원문을 이어 붙인 것이 섞여 있다.
            if (t instanceof BusinessException be && be.getHttpStatus() != null
                    && be.getHttpStatus().is4xxClientError()
                    && be.getMessage() != null) {
                return be.getMessage();
            }
        }
        return null;
    }

    /** 문장 끝에 그 언어의 오류 ID 를 붙인다 — referenceId 가 null·blank 면 문장 그대로. language 가 null 이면 한국어. */
    public static String withReference(String sentence, String referenceId, UiLanguage language) {
        if (referenceId == null || referenceId.isBlank()) {
            return sentence;
        }
        return sentence + PersonSentence.ERROR_ID.in(language).formatted(referenceId);
    }

    /**
     * 운영자 기록(trace·로그·예외 message)에 남길 원문. <b>사용자 자리에는 쓰지 않는다</b> — {@link #userMessage}.
     *
     * <p>⚠️ {@code throwable.getMessage()} 를 그대로 쓰면 안 된다: {@code new XxxException(cause)} 는
     * message 를 {@code cause.toString()} 으로 <b>자동 생성</b>하므로 클래스 FQN 이 앞에 붙고,
     * {@link CompletionException} 이 async 경계에서 거의 항상 이 형태로 감싼다. 여기서 그 껍질을 벗긴다.
     */
    public static String rootMessage(Throwable throwable) {
        if (throwable == null) {
            return "Unknown error";
        }
        Throwable current = throwable;
        // async 래퍼는 문구가 있어도 벗긴다 — 그 문구 자체가 신뢰할 수 없는 자동 생성물이다.
        while ((current instanceof CompletionException || current instanceof ExecutionException)
                && current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        for (Throwable c = current; c != null; c = (c.getCause() == c ? null : c.getCause())) {
            String message = c.getMessage();
            if (message != null && !message.isBlank() && !isDerivedFromCause(c, message)) {
                return message;
            }
        }
        return current.getClass().getSimpleName();
    }

    /**
     * {@code new RuntimeException(cause)} 처럼 message 를 {@code cause.toString()} 으로 자동 생성한
     * 프레임인가 — 그런 프레임의 문구는 FQN 접두사 그 자체라 원인을 말하지 않는다.
     * cause 가 없는 마지막 프레임은 항상 false 이므로 탐색은 반드시 실제 문구에서 끝난다.
     */
    private static boolean isDerivedFromCause(Throwable throwable, String message) {
        Throwable cause = throwable.getCause();
        return cause != null && cause != throwable && message.equals(cause.toString());
    }

    /**
     * CompletableFuture .exceptionally() 핸들러에서 사용.
     * CompletionException을 벗기고, RuntimeException이면 그대로 rethrow,
     * checked exception이면 FatalAgentException으로 wrap.
     */
    public static RuntimeException rethrow(Throwable throwable) {
        throw unwrap(throwable);
    }

    /**
     * CompletionException을 벗기고 RuntimeException으로 변환.
     * completeExceptionally() 등 예외 객체가 필요한 곳에서 사용.
     */
    public static RuntimeException unwrap(Throwable throwable) {
        Throwable cause = throwable instanceof CompletionException && throwable.getCause() != null
                ? throwable.getCause() : throwable;
        if (cause instanceof RuntimeException) {
            return (RuntimeException) cause;
        }
        return new FatalAgentException(cause.getMessage(), cause);
    }
}
