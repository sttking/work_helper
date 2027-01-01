package com.daquv.quvi.config.filter;

import com.daquv.quvi.service.audit.AuditOrigin;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * 요청마다 requestId 를 MDC 에 심고 응답 헤더로 돌려준다. async 경계 전파는 {@code Async}·ThreadContextTaskDecorator 소관.
 *
 * <p>값은 Audit Log 줄의 요청 ID 와 같은 규칙({@link AuditOrigin#requestIdOf})으로 고른다 — 한 요청은 ID 하나다. 이 필터는
 * 인증보다 앞에 돌아 앞단(web_quvi)이 실어 보낸 ID 를 아직 믿을 수 없다. 그래서 먼저 프록시의 값이나 새 값으로 앉히고, 신원이
 * 선 자리에서 인증 필터가 {@link #adoptTrusted} 로 다시 앉힌다.
 */
@Component
@Order(MdcFilter.ORDER)
public class MdcFilter extends OncePerRequestFilter {

    // 맨 앞 filter 들의 순서는 여기서만 정한다 — 같은 순위면 둘의 선후가 bean 등록 순서에 맡겨진다.
    public static final int ORDER = Ordered.HIGHEST_PRECEDENCE;
    public static final int SLOW_REQUEST_ORDER = ORDER + 1;
    // 요청 ID 가 앉은 뒤라야 503 본문이 그것을 싣는다. 기동 중 503 도 slow request 로 재진다.
    public static final int READINESS_GATE_ORDER = ORDER + 2;
    // 기동 중에는 이관을 기다리라는 답이 먼저다. Spring Security(-100)보다 앞 — 인증이 DB 를 읽기 전에 거절한다.
    public static final int LICENSE_GATE_ORDER = ORDER + 3;
    // 두 문을 지난 요청만 이 instance 가 답하는 일이다.
    public static final int IN_FLIGHT_ORDER = ORDER + 4;

    public static final String REQUEST_ID_KEY = "requestId";
    public static final String REQUEST_ID_HEADER = "X-Request-Id";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        try {
            String requestId = AuditOrigin.requestIdOf(request, null);
            seat(request, response, requestId != null ? requestId : UUID.randomUUID().toString());

            // 다음 필터 체인 실행
            filterChain.doFilter(request, response);
        } finally {
            // 요청 처리 완료 후 MDC 정리 (메모리 누수 방지)
            MDC.clear();
        }
    }

    /**
     * 신원이 선 뒤 요청 ID 를 다시 고른다 — 앞단이 API key 로 선 호출이면 그 앞단이 실어 보낸 값이 이 요청의 ID 가 된다.
     *
     * <p>계약: 이 필터 안쪽의 요청 thread 에서 부른다. 이 필터가 돌지 않은 요청에는 아무것도 하지 않는다 —
     * 여기서 MDC 를 채우면 비울 자리가 없다. 다시 앉히기 전에 찍힌 줄(인증 실패 로그 등)은 먼저 정한 ID 를 든다.
     */
    public static void adoptTrusted(HttpServletRequest request, HttpServletResponse response,
                                    Authentication authentication) {
        String current = MDC.get(REQUEST_ID_KEY);
        if (current == null) {
            return;
        }
        String trusted = AuditOrigin.requestIdOf(request, authentication);
        if (trusted != null && !trusted.equals(current)) {
            seat(request, response, trusted);
        }
    }

    /** 이 요청의 ID. 요청 밖이면 null. */
    public static String currentRequestId() {
        return MDC.get(REQUEST_ID_KEY);
    }

    // request attribute 에도 둔다 — 이 필터가 finally 에서 MDC 를 비운 뒤 도는 error dispatch(ErrorIdErrorAttributes)가 읽는다.
    private static void seat(HttpServletRequest request, HttpServletResponse response, String requestId) {
        MDC.put(REQUEST_ID_KEY, requestId);
        request.setAttribute(REQUEST_ID_KEY, requestId);
        response.setHeader(REQUEST_ID_HEADER, requestId);
    }
}
