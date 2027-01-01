package com.daquv.quvi.config.security;

import com.daquv.quvi.config.filter.MdcFilter;
import com.daquv.quvi.service.sql.access.AttributeMappingService;
import com.daquv.quvi.service.audit.AuditOrigin;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.access.RequestAttributeWire;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class QuviAuthenticationFilter extends OncePerRequestFilter {

    private final List<AuthenticationStrategy> strategies;
    private final AttributeMappingService attributeMappingService;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        Authentication authentication = null;
        for (AuthenticationStrategy strategy : strategies) {
            authentication = strategy.authenticate(request);
            if (authentication != null) break;
        }

        if (authentication != null) {
            SecurityContextHolder.getContext().setAuthentication(authentication);
            // 앞단이 실어 보낸 요청 ID 는 신원과 같은 신뢰로만 받는다 — 그 신뢰가 서는 자리가 여기다.
            MdcFilter.adoptTrusted(request, response, authentication);
            // Request Attribute 도 같다 — 신원을 세운 앞단이 실은 값만 받는다. quvi-data 에 직접 로그인한 session 은 헤더에 아무 부서나
            // 적어 Access Rule 자리를 채울 수 있으므로 빈 채로 둔다. MCP token 전략이 세운 값은 덮지 않는다.
            if (AuditOrigin.delegated(request, authentication)) {
                RequestAttributeContext.set(RequestAttributes.of(attributeMappingService.applyNames(
                        RequestAttributeWire.decodeRaw(request.getHeader(RequestAttributeWire.HEADER)))));
            }
        }

        filterChain.doFilter(request, response);
    }
}
