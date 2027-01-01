package com.daquv.quviagent.license;

import com.daquv.quviagent.contract.ErrorEnvelope;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * License 가 서비스를 거절하면 모든 요청을 여기서 돌려보낸다 — 어느 filter·controller 보다 앞이라 DB 를 읽지도 쓰지도 않는다.
 * 상태 경로({@code /health/*}·{@code /info})만 지난다. quvi-data 의 같은 이름 filter 와 같은 답이다: MCP 의 {@code tools/call} 은
 * 도구 결과의 거절 문구, 그 밖의 MCP 요청은 JSON-RPC 오류, 나머지는 403 과 {@link ErrorEnvelope}.
 */
@Component
// After the filter that knows whose language to refuse in.
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class LicenseGateFilter extends OncePerRequestFilter {

    static final int JSON_RPC_REFUSED = -32003;
    static final String CODE = "license.refused";
    private static final Set<String> STATUS_PATHS = Set.of("/health/live", "/health/ready", "/health", "/info");
    private static final int MAX_PEEK_BYTES = 1 << 20;

    private final DeploymentLicense license;
    private final ObjectMapper objectMapper;

    public LicenseGateFilter(DeploymentLicense license, ObjectMapper objectMapper) {
        this.license = license;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return STATUS_PATHS.contains(path(request));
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
        if (path(request).startsWith("/mcp") && "POST".equals(request.getMethod())) {
            // JSON-RPC 의 답은 200 이다 — 4xx 를 받은 client 는 본문을 읽지 않고 연결 실패로만 보인다.
            response.setStatus(HttpServletResponse.SC_OK);
            response.getWriter().write(objectMapper.writeValueAsString(jsonRpcRefusal(request, refusal)));
            return;
        }
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.getWriter().write(objectMapper.writeValueAsString(new ErrorEnvelope(CODE, refusal, false, null)));
    }

    private ObjectNode jsonRpcRefusal(HttpServletRequest request, String refusal) {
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
