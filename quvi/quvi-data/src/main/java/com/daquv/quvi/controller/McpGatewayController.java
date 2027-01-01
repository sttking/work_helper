package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.toolpolicy.McpGatewayService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * MCP Gateway 화면의 표면 — Tool Policy 와 신원 연결. 호출 기록은 Audit Log 의 {@code tool.} 줄이라 따로 없다.
 */
@RestController
@RequestMapping("/mcp-gateway")
@RequiredArgsConstructor
public class McpGatewayController {

    private final McpGatewayService gatewayService;

    @GetMapping("/tool-policies")
    public ResponseEntity<SuccessResponse<McpGatewayService.ToolPolicies>> toolPolicies(
            @RequestParam(required = false) String source) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(source == null || source.isBlank()
                ? gatewayService.toolPolicies() : gatewayService.toolPolicies(source)));
    }

    @PostMapping("/tool-policies/default")
    public ResponseEntity<SuccessResponse<McpGatewayService.ToolPolicies>> setDefault(
            @RequestBody Map<String, Object> body) {
        AuthContext.requireUniverseAdminAccess();
        // 빠지거나 Boolean 이 아닌 값을 허용으로 읽으면 `{}` 한 번이나 필드명 오타에 기본 차단이 기본 허용으로 뒤집힌다.
        // Map<String, Boolean> 은 Jackson 이 문자열 "false" 를 false 로 바꿔 주므로 Object 로 받아 JSON 타입 그대로 본다.
        if (!(body.get("defaultAllow") instanceof Boolean defaultAllow)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "defaultAllow must be a boolean");
        }
        return ResponseEntity.ok(SuccessResponse.success(gatewayService.setDefaultAllow(defaultAllow)));
    }

    @PostMapping("/tool-policies/{tool}")
    public ResponseEntity<SuccessResponse<McpGatewayService.ToolPolicies>> put(@PathVariable String tool,
            @RequestBody ToolPolicyService.Policy policy) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(gatewayService.put(tool, policy)));
    }

    @PostMapping("/tool-policies/{tool}/delete")
    public ResponseEntity<SuccessResponse<McpGatewayService.ToolPolicies>> remove(@PathVariable String tool) {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(gatewayService.remove(tool)));
    }

    /** MCP Server 마다 신원이 어떻게 이어지는가 — 인증 방식과 사용자별 grant 수. */
    @GetMapping("/identity")
    public ResponseEntity<SuccessResponse<List<McpGatewayService.ServerIdentity>>> identity() {
        AuthContext.requireUniverseAdminAccess();
        return ResponseEntity.ok(SuccessResponse.success(gatewayService.identity()));
    }
}
