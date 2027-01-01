package com.daquv.quvi.exception;

/**
 * 실행 경로가 문장을 DB 로 보내지 않고 거절했다 — 관문이 거부했거나 실행 주체로 전환하지 못했다.
 * 다시 해도 같은 결과라, 일시적 실행 실패와 타입으로 가른다. DB 가 문장을 거부한 {@link StatementRefusedException} 과 다르다.
 */
public class RefusedBeforeExecutionException extends BusinessException {

    public RefusedBeforeExecutionException(ExceptionMessage exceptionMessage, String detail) {
        super(exceptionMessage, detail);
    }

    public RefusedBeforeExecutionException(ExceptionMessage exceptionMessage, String detail, Throwable cause) {
        super(exceptionMessage, detail, cause);
    }
}
