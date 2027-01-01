package com.daquv.quviagent.relay;

import java.io.IOException;

import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 릴레이의 전용 listener 가 켜진 배포에서 포트마다 문을 가른다 — 릴레이 포트는 릴레이 경로({@link RelayFace#PATH})만 답하고 다른 경로는 404,
 * 나머지 포트(agent 의 API)는 릴레이 경로가 404. 요청이 어느 포트로 들어왔는지는 연결이 정하고 헤더는 정하지 못한다.
 *
 * <p>트랩: 경로는 날것({@code getRequestURI})과 컨테이너가 풀고 정규화한 것({@code getServletPath}) 둘 다 본다. 릴레이 포트는 둘이 모두 릴레이
 * 경로일 때만 열고(날것만 보면 {@code /mcp-relay/../api/auth/x} 가 다른 문으로 간다), API 포트는 둘 중 하나라도 릴레이 경로면 닫는다.
 */
final class RelayDoorFilter extends OncePerRequestFilter {

    private final int relayPort;

    RelayDoorFilter(int relayPort) {
        this.relayPort = relayPort;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean raw = RelayFace.PATH.equals(request.getRequestURI());
        boolean decoded = RelayFace.PATH.equals(decodedPath(request));
        boolean open = request.getLocalPort() == relayPort ? raw && decoded : !raw && !decoded;
        if (!open) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        chain.doFilter(request, response);
    }

    private static String decodedPath(HttpServletRequest request) {
        String info = request.getPathInfo();
        return request.getServletPath() + (info == null ? "" : info);
    }
}
