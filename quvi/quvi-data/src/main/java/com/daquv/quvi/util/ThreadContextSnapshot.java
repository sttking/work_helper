package com.daquv.quvi.util;

import java.util.Map;

import org.slf4j.MDC;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import com.daquv.quvi.config.observability.RequestDbStats;
import com.daquv.quvi.service.audit.AuditOrigin;
import com.daquv.quvi.service.sql.mask.MaskingViewer;

/**
 * 한 스레드의 "누가, 어느 요청을 위해 일하는가" — MDC·신원·요청 속성·요청 DB 누적·LLM 취소 handle·Masking 관리 화면 묶음·
 * Audit Log 의 요청 없음 표시.
 * 일이 다른 스레드로 건널 때 제출하는 쪽에서 {@link #capture()} 하고 일하는 쪽에서 {@link #bind()} 한다.
 *
 * <p>함정: 스레드에 묶인 문맥을 새로 두면 여기에 더한다 — 건너는 자리마다 손으로 옮기면 한쪽에만 더해져 갈라진다.
 */
public final class ThreadContextSnapshot {

    /** 심은 문맥을 걷고 심기 전 문맥으로 되돌린다. 예외를 던지지 않는다. */
    @FunctionalInterface
    public interface Binding extends AutoCloseable {
        @Override
        void close();
    }

    private final Map<String, String> mdc;
    private final SecurityContext actor;
    private final RequestAttributes request;
    private final RequestDbStats dbStats;
    // 놓치면 agent tool 에서 관리 화면 묶음의 "가림" 예외가 빠진다.
    private final MaskingViewer.Scope maskingScope;
    // 놓치면 agent 의 도구 호출이 옮겨 온 요청 문맥을 읽어 그 turn 을 연 요청의 출처를 단다.
    private final boolean auditWithoutRequest;

    private ThreadContextSnapshot(Map<String, String> mdc, SecurityContext actor, RequestAttributes request,
                                  RequestDbStats dbStats, MaskingViewer.Scope maskingScope,
                                  boolean auditWithoutRequest) {
        this.mdc = mdc;
        this.actor = actor;
        this.request = request;
        this.dbStats = dbStats;
        this.maskingScope = maskingScope;
        this.auditWithoutRequest = auditWithoutRequest;
    }

    public static ThreadContextSnapshot capture() {
        return new ThreadContextSnapshot(MDC.getCopyOfContextMap(), SecurityContextHolder.getContext(),
                RequestContextHolder.getRequestAttributes(), RequestDbStats.current(),
                MaskingViewer.currentScope(), AuditOrigin.isWithoutRequest());
    }

    /**
     * 이 스레드에 찍어 둔 문맥을 심는다. 반환 핸들은 반드시 {@code finally}(try-with-resources)에서 닫는다 — 안 닫으면 풀
     * 스레드에 남아 다음 작업이 남의 신원으로 돈다.
     */
    public Binding bind() {
        Map<String, String> previousMdc = MDC.getCopyOfContextMap();
        SecurityContext previousActor = SecurityContextHolder.getContext();
        RequestAttributes previousRequest = RequestContextHolder.getRequestAttributes();
        MaskingViewer.Scope previousMasking = MaskingViewer.currentScope();
        RequestDbStats.Binding boundStats = RequestDbStats.bind(dbStats);
        AuditOrigin.Scope boundAudit = AuditOrigin.bindWithoutRequest(auditWithoutRequest);
        setMdc(mdc);
        SecurityContextHolder.setContext(actor);
        setRequest(request);
        MaskingViewer.set(maskingScope);
        // 걷어낼 때 "비우기" 가 아니라 "되돌리기" 다 — 이미 끝난 future 에 이어 붙인 일은 제출한 스레드에서 그대로 돌고,
        // 거기서 비우면 그 스레드가 제 신원을 잃는다.
        return () -> {
            boundAudit.close();
            boundStats.close();
            setMdc(previousMdc);
            if (previousActor.getAuthentication() == null) {
                SecurityContextHolder.clearContext();
            } else {
                SecurityContextHolder.setContext(previousActor);
            }
            setRequest(previousRequest);
            MaskingViewer.set(previousMasking);
        };
    }

    private static void setMdc(Map<String, String> map) {
        if (map == null) {
            MDC.clear();
        } else {
            MDC.setContextMap(map);
        }
    }

    private static void setRequest(RequestAttributes attributes) {
        if (attributes == null) {
            RequestContextHolder.resetRequestAttributes();
        } else {
            RequestContextHolder.setRequestAttributes(attributes);
        }
    }
}
