package com.daquv.quvi.config.filter;

import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 기동 이관이 끝나기 전에 온 요청을 503 으로 돌려보낸다.
 *
 * <p>내장 Tomcat 은 context refresh 끝에 요청을 받기 시작하고, 기동 이관({@code ApplicationRunner})은 그 뒤에 돈다.
 * 그 사이 요청은 이관 전 상태를 읽고 쓴다 — main 의 Eval Case 가 0건으로 보이고, 그때 만든 branch 의 merge 가 그것을
 * 지운다. Boot 는 runner 가 모두 끝난 뒤에야 readiness 를 {@code ACCEPTING_TRAFFIC} 으로 올린다(WAR 도 같은
 * {@code SpringApplication.run} 을 탄다). 종료가 시작되면 다시 {@code REFUSING_TRAFFIC} 이라 새 요청은 여기서 멈춘다.
 */
@Component
@Order(MdcFilter.READINESS_GATE_ORDER)
@RequiredArgsConstructor
public class ReadinessGateFilter extends OncePerRequestFilter {

    static final String RETRY_AFTER_SECONDS = "5";
    static final String STARTING = "서버가 기동 중입니다. 잠시 후 다시 시도해주세요.";
    static final String SHUTTING_DOWN = "서버가 종료 중입니다. 잠시 후 다시 시도해주세요.";

    private final ApplicationAvailability availability;
    private final ObjectMapper objectMapper;

    // 상태 경로는 닫지 않는다 — 막으면 기동 중인 instance 와 죽은 instance 를 앞단이 가를 수 없다.
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return ProbePaths.ALL.contains(request.getRequestURI().substring(request.getContextPath().length()));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if (availability.getReadinessState() == ReadinessState.ACCEPTING_TRAFFIC) {
            filterChain.doFilter(request, response);
            return;
        }
        response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
        response.setHeader(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(objectMapper.writeValueAsString(GlobalExceptionHandler.body(
                HttpStatus.SERVICE_UNAVAILABLE, shuttingDown() ? SHUTTING_DOWN : STARTING)));
    }

    // 기동 중에는 readiness 변경 사건이 한 번도 없다(초기값이 거절) — 거절로 바뀐 사건이 있으면 받다가 종료에 들어선 것이다.
    private boolean shuttingDown() {
        return availability.getLastChangeEvent(ReadinessState.class) != null;
    }
}
