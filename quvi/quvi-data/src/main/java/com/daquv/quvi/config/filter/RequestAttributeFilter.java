package com.daquv.quvi.config.filter;

import java.io.IOException;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.access.RequestAttributes;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 요청 스코프의 Request Attribute 를 빈 것으로 열고 요청이 끝나면 비운다. 값을 세우는 것은 신원이 선 자리다 — 인증 필터가 앞단의
 * API key 로 선 요청에만 헤더 값을 받고, MCP 의 token·session 전략이 제 값을 세운다.
 *
 * <p><b>함정</b>: 여기서 헤더를 읽어 세우면 안 된다 — 인증보다 앞이라 누가 실었는지 모른다. quvi-data 에 직접 로그인한 session 이
 * 헤더에 아무 부서나 적어 Access Rule 자리를 채운다.
 *
 * <p><b>함정</b>: 세운 값은 요청 스레드에만 산다. Workflow 처럼 다른 스레드로 넘어가는
 * 경로는 진입에서 {@link RequestAttributeContext#current()} 로 <b>복사해 들고 간다</b> — 스레드를
 * 따라가게 만들면 풀린 스레드에 남아 다음 요청이 남의 권한값을 본다.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RequestAttributeFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        // 빈 것으로 먼저 연다 — WebSocket 메시지를 처리한 스레드는 그 접속의 속성을 지우지 않고 남겨 둔다.
        RequestAttributeContext.set(RequestAttributes.empty());
        try {
            filterChain.doFilter(request, response);
        } finally {
            RequestAttributeContext.clear();
        }
    }
}
