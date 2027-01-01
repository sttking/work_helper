package com.daquv.quvi.exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public class BusinessException extends RuntimeException {

    private final HttpStatus httpStatus;
    private final String message;
    // 같은 HTTP status 를 나눠 쓰는 사건을 호출부가 가르는 근거 — message 는 detail 로 덮여 판정에 못 쓴다.
    // HttpStatus 로 직접 만든 예외는 null 이다.
    private final ExceptionMessage exceptionMessage;

    public BusinessException(HttpStatus httpStatus, String message) {
        this.httpStatus = httpStatus;
        this.message = message;
        this.exceptionMessage = null;
    }

    public BusinessException(ExceptionMessage exceptionMessage) {
        this.httpStatus = exceptionMessage.getHttpStatus();
        this.message = exceptionMessage.getMessage();
        this.exceptionMessage = exceptionMessage;
    }

    public BusinessException(ExceptionMessage exceptionMessage, String detail) {
        this.httpStatus = exceptionMessage.getHttpStatus();
        this.message = detail;
        this.exceptionMessage = exceptionMessage;
    }

    public BusinessException(ExceptionMessage exceptionMessage, String detail, Throwable cause) {
        super(detail, cause);
        this.httpStatus = exceptionMessage.getHttpStatus();
        this.message = detail;
        this.exceptionMessage = exceptionMessage;
    }
}