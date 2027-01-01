package com.daquv.quvi.exception;

import com.daquv.quvi.config.filter.MdcFilter;
import com.daquv.quvi.exception.agent.AgentExceptions;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.boot.web.servlet.error.DefaultErrorAttributes;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.WebRequest;

import java.util.Map;

/**
 * 프레임워크 기본 오류 본문({@code /error})에도 {@code errorId} 를 싣는다 — filter 밖으로 새어 나간 예외(인증 전략의 조회 실패 등)는
 * {@link GlobalExceptionHandler} 를 거치지 않고 이리로 떨어진다. 서버 오류(5xx)는 중앙 처리기처럼 정해진 문구 끝에 ID 를 붙인다.
 */
@Slf4j
@Component
public class ErrorIdErrorAttributes extends DefaultErrorAttributes {

    @Override
    public Map<String, Object> getErrorAttributes(WebRequest webRequest, ErrorAttributeOptions options) {
        Map<String, Object> attributes = super.getErrorAttributes(webRequest, options);
        // error dispatch 에서는 MdcFilter 가 다시 돌지 않고 MDC 도 이미 비어 있다 — 그 필터가 남긴 request attribute 를 읽는다.
        Object id = webRequest.getAttribute(MdcFilter.REQUEST_ID_KEY, RequestAttributes.SCOPE_REQUEST);
        String errorId = id instanceof String s ? s : AgentExceptions.currentReferenceId();
        if (errorId == null) {
            return attributes;
        }
        attributes.put("errorId", errorId);
        HttpStatus status = attributes.get("status") instanceof Integer code ? HttpStatus.resolve(code) : null;
        if (status != null && status.is5xxServerError()) {
            // 원문은 본문에 싣지 않는다 — 컨테이너가 남기는 스택 줄은 MDC 가 비워진 뒤라 ID 가 없어, 이 줄이 ID 와 원인을 잇는다.
            Throwable error = getError(webRequest);
            if (error != null) {
                log.error("Unhandled exception outside the handlers [오류 ID: {}]", errorId, error);
            }
            attributes.put("message", "알 수 없는 에러가 발생했습니다. (오류 ID: " + errorId + ")");
        }
        return attributes;
    }
}
