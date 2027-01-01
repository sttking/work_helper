package com.daquv.quvi.config.filter;

import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.daquv.quvi.service.auth.DeploymentLicense;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * License 가 서비스를 거절하면 모든 요청을 여기서 돌려보낸다 — 인증·controller 에 닿지 않으므로 DB 를 읽지도 쓰지도 않는다.
 * 상태 경로만 지난다(License 상태도 거기서 보인다).
 *
 * <p>MCP 는 client 가 읽는 자리로 답한다: {@code tools/call} 은 도구 결과의 거절 문구({@code isError}), 그 밖의 요청은 JSON-RPC
 * 오류. OAuth 의 code·token 발급과 수락도 이 문 뒤에 있다.
 */
@Component
@Order(MdcFilter.LICENSE_GATE_ORDER)
@RequiredArgsConstructor
public class LicenseGateFilter extends OncePerRequestFilter {

    // JSON-RPC 의 서버 정의 오류 영역(-32000 ~ -32099).
    static final int JSON_RPC_REFUSED = -32003;
    // MCP 요청 하나의 id·method 만 읽으면 된다 — 더 큰 본문은 읽지 않고 JSON-RPC 오류로 답한다.
    private static final int MAX_PEEK_BYTES = 1 << 20;

    private final DeploymentLicense license;
    private final ObjectMapper objectMapper;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return ProbePaths.ALL.contains(path(request));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String refusal = license.refusal();
        if (refusal == null) {
            filterChain.doFilter(request, response);
            return;
        }
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        if (path(request).startsWith("/mcp") && "POST".equals(request.getMethod())
                && !McpServer.SECRET_CARD_MATCHER.matches(request)) {
            // JSON-RPC 의 답은 200 이다 — 4xx 를 받은 client 는 본문을 읽지 않고 연결 실패로만 보인다.
            response.setStatus(HttpServletResponse.SC_OK);
            response.getWriter().write(objectMapper.writeValueAsString(jsonRpcRefusal(request, refusal)));
            return;
        }
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.getWriter().write(objectMapper.writeValueAsString(
                GlobalExceptionHandler.body(HttpStatus.FORBIDDEN, refusal)));
    }

    private ObjectNode jsonRpcRefusal(HttpServletRequest request, String refusal) throws IOException {
        JsonNode call = peek(request);
        ObjectNode answer = objectMapper.createObjectNode().put("jsonrpc", "2.0");
        answer.set("id", call != null && call.has("id") ? call.get("id") : null);
        if (call != null && "tools/call".equals(call.path("method").asText())) {
            ObjectNode result = answer.putObject("result");
            result.putArray("content").addObject().put("type", "text").put("text", refusal);
            result.put("isError", true);
        } else {
            answer.putObject("error").put("code", JSON_RPC_REFUSED).put("message", refusal);
        }
        return answer;
    }

    private JsonNode peek(HttpServletRequest request) {
        try (InputStream in = request.getInputStream()) {
            byte[] body = in.readNBytes(MAX_PEEK_BYTES + 1);
            if (body.length > MAX_PEEK_BYTES) {
                return null;
            }
            JsonNode node = objectMapper.readTree(body);
            return node != null && node.isObject() ? node : null;
        } catch (IOException e) {
            return null;
        }
    }

    private static String path(HttpServletRequest request) {
        return request.getRequestURI().substring(request.getContextPath().length());
    }
}
