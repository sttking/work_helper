package com.daquv.quviagent.llm.common;

import java.util.concurrent.CompletionException;
import java.util.regex.Pattern;

import lombok.extern.slf4j.Slf4j;

/**
 * provider 클라이언트가 실패를 어떻게 내보내는가 — 호출 본문의 {@code catch}({@link #translateCall})와
 * {@code CompletableFuture.exceptionally}({@link #translate}). 분류된 실패({@link LlmException})는 그대로,
 * 그 밖은 {@link RuntimeException} 으로 싸서 내보낸다. 클라이언트마다 따로 들면 분류 규칙을 고칠 때 모든 자리를 같이 고쳐야 한다.
 */
@Slf4j
public final class LlmFailures {

    // 운영자가 llm_url 에 ?key=·api_key= 를 실으면 provider 실패 문구에 섞여 온다 — 화면과 로그가 같은 것으로 가린다
    private static final Pattern KEY_PARAM = Pattern.compile("(?i)(key=)[^&\\s\"]+");
    // 자격증명 파일을 못 읽은 실패는 문구에 서버의 절대 경로를 싣는다(FileNotFoundException 등). 경로는 공백·괄호·따옴표·=·,·: 뒤에서
    // 시작할 때만 잡는다 — URL 의 경로(https://host/v1)는 앞이 호스트 글자라 남는다
    private static final Pattern ABSOLUTE_PATH = Pattern.compile(
            "(?<![^\\s(\\[\"'=,:])(?:(?:/[^\\s/\"'()<>\\[\\],;]+)+/?|[A-Za-z]:\\\\[^\\s\"'()<>]+)");

    private LlmFailures() {
    }

    /** 실패 문구 속 {@code key=} 쿼리 값을 가린다. 화면이든 로그든 provider 문구를 내보내기 전에 거친다. */
    public static String redactKeys(String message) {
        return message == null ? null : KEY_PARAM.matcher(message).replaceAll("$1***");
    }

    /**
     * 실패 문구 속 서버 파일 경로를 가린다. 로그에는 남겨도 되지만 화면에 가는 provider 문구는 내보내기 전에 거친다 —
     * provider 응답 속 API 경로({@code /v1/responses})도 같이 가려진다.
     */
    public static String redactPaths(String message) {
        return message == null ? null : ABSOLUTE_PATH.matcher(message).replaceAll("[경로]");
    }

    /**
     * @param logLabel      분류되지 않은 실패를 ERROR 로 남길 때의 앞머리. null 이면 남기지 않는다 —
     *                      {@link #translateCall} 이 이미 남긴 실패도 남기지 않는다
     * @param messagePrefix 던지는 예외 문구의 앞머리
     * @return 던질 예외 — 호출한 쪽이 {@code throw} 한다
     */
    public static RuntimeException translate(String logLabel, String messagePrefix, Throwable throwable) {
        Throwable cause = unwrapCompletion(throwable);
        if (cause instanceof LlmException llmException) {
            return llmException;
        }
        // translateCall 이 이미 ERROR 로 남긴 실패를 또 남기면 한 번의 실패가 두 건으로 셈해진다
        if (logLabel != null && !(cause instanceof LoggedCallFailure)) {
            log.error("{}", logLabel, cause);
        }
        return new RuntimeException(messagePrefix + rootMessage(throwable), throwable);
    }

    /**
     * provider 호출 본문의 {@code catch} 가 무엇을 던지나 — 컨텍스트 초과로 읽히는 실패는 {@link ContextOverflowException},
     * 그 밖의 분류된 실패는 그대로, 나머지는 {@code failureLabel} 을 문구로 단 {@link RuntimeException}.
     *
     * @return 던질 예외 — 호출한 쪽이 {@code throw} 한다
     */
    public static RuntimeException translateCall(String failureLabel, Exception e) {
        if (e instanceof LlmException llmException) {
            // 413 을 나르는 LlmHttpException 도 LlmException 이다 — 분류됐다고 그대로 내보내면 압축 후 재시도 경로를 놓친다.
            if (!(e instanceof ContextOverflowException) && ContextOverflowException.indicatesOverflow(e)) {
                return new ContextOverflowException("Context overflow: " + e.getMessage(), e);
            }
            return llmException;
        }
        log.error("{}", failureLabel, e);
        if (ContextOverflowException.indicatesOverflow(e)) {
            return new ContextOverflowException("Context overflow: " + e.getMessage(), e);
        }
        return new LoggedCallFailure(failureLabel, e);
    }

    private static final class LoggedCallFailure extends RuntimeException {
        LoggedCallFailure(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** 비동기 래퍼({@link CompletionException})를 벗긴다. */
    public static Throwable unwrapCompletion(Throwable throwable) {
        Throwable cause = throwable;
        while (cause instanceof CompletionException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    /** 원인 사슬의 끝 — 문구가 없으면 예외 이름. */
    public static String rootMessage(Throwable throwable) {
        Throwable cause = throwable;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause.getMessage() != null ? cause.getMessage() : cause.getClass().getSimpleName();
    }
}
