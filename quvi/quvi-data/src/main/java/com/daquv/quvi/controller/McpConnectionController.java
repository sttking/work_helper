package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.service.mcp.server.McpConnectionService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 밖의 agent 에 데이터 표면을 붙이는 데 옮겨 적을 것 — 로그인한 누구나 읽는다. 주소는 비밀이 아니고(OAuth 발견 문서가 인증 없이
 * 낸다), 붙인 뒤의 신원·권한은 그 연결의 token 이 정한다. MCP 서버가 꺼진 배포는 {@code enabled: false} 만 낸다.
 */
@RestController
@RequestMapping("/mcp-connection")
@RequiredArgsConstructor
public class McpConnectionController {

    private final ObjectProvider<McpConnectionService> connectionService;

    @GetMapping
    public ResponseEntity<SuccessResponse<Map<String, Object>>> connection() {
        Map<String, Object> body = new LinkedHashMap<>();
        McpConnectionService service = connectionService.getIfAvailable();
        body.put("enabled", service != null);
        if (service != null) {
            McpConnectionService.Connection connection = service.connectionOf(AuthContext.getCurrentUserId());
            body.put("url", connection.url());
            body.put("serverName", connection.serverName());
            body.put("tools", connection.tools());
            body.put("reachableFromInternet", connection.reachableFromInternet());
        }
        return ResponseEntity.ok(SuccessResponse.success(body));
    }
}
