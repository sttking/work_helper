package com.daquv.quvi.exception;

import org.springframework.beans.TypeMismatchException;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponse;

/**
 * Spring MVC 가 요청을 거절하며 던진 예외가 정한 HTTP 상태. {@link GlobalExceptionHandler} 와 따로 두는 것은
 * Spring 의 {@link ErrorResponse} 가 본문 dto 와 이름이 같아서다.
 */
final class SpringRequestRejection {

    private SpringRequestRejection() {
    }

    /** Spring 이 상태를 정한 예외면 그 상태, 아니면 null. */
    static HttpStatus statusOf(Throwable e) {
        if (e instanceof ErrorResponse spring) {
            return HttpStatus.resolve(spring.getStatusCode().value());
        }
        // 숫자 자리에 글자가 온 query parameter — ErrorResponse 를 구현하지 않지만 Spring 의 기본 처리도 400 이다.
        if (e instanceof TypeMismatchException) {
            return HttpStatus.BAD_REQUEST;
        }
        return null;
    }
}
