package com.daquv.quvi.config;

import com.daquv.quvi.service.sql.mask.AdminScreenGroup;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 관리 화면 묶음의 요청에 그 묶음을 세운다 — 그 요청이 내는 SQL 결과에 Masking Exception 이 걸린다. 경로 목록은
 * {@link WebMvcConfig} 가 든다.
 */
public class MaskingGroupInterceptor implements HandlerInterceptor {

    private final MaskingViewer.Scope scope;

    public MaskingGroupInterceptor(AdminScreenGroup group) {
        this.scope = new MaskingViewer.Scope(group, false);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        MaskingViewer.set(scope);
        return true;
    }

    // 풀 스레드라 남기면 다음 요청이 남의 묶음으로 가려진다.
    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
                                Exception ex) {
        MaskingViewer.set(null);
    }
}
