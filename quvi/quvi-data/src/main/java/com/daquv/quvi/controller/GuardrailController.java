package com.daquv.quvi.controller;

import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService;
import com.daquv.quvi.service.guardrail.GuardrailRule;
import com.daquv.quvi.service.guardrail.GuardrailScope;
import com.daquv.quvi.service.guardrail.GuardrailService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * MCP Gateway 화면의 Guardrail 표면 — 정책 편집, 시험, 이벤트. 검사 자체는 tool 을 부르는 경로({@code McpServerController})가 한다.
 */
@RestController
@RequestMapping("/mcp-gateway/guardrail")
@RequiredArgsConstructor
public class GuardrailController {

    private final GuardrailPolicyService policyService;
    private final GuardrailService guardrailService;
    private final GuardrailScope scope;

    @GetMapping
    public ResponseEntity<SuccessResponse<GuardrailService.Overview>> overview() {
        return ok(guardrailService.overview(scope.viewer()));
    }

    // 쓰기는 층(layer = deployment | universe)을 고른다 — 배포 규칙은 System Admin 만, Universe 규칙은 그 사람이 선 Universe 의 것.
    @PostMapping("/mode")
    public ResponseEntity<SuccessResponse<GuardrailService.Overview>> setMode(@RequestParam String layer,
            @RequestBody Map<String, String> body) {
        GuardrailPolicyService.Mode mode = GuardrailPolicyService.Mode.valueOf(String.valueOf(body.get("mode")));
        policyService.setMode(scope.writable(layer), mode);
        return overview();
    }

    @PostMapping("/rules/{id}")
    public ResponseEntity<SuccessResponse<GuardrailService.Overview>> put(@PathVariable String id,
            @RequestParam String layer, @RequestBody GuardrailRule rule) {
        policyService.put(scope.writable(layer), id, rule);
        return overview();
    }

    @PostMapping("/rules/{id}/delete")
    public ResponseEntity<SuccessResponse<GuardrailService.Overview>> remove(@PathVariable String id,
            @RequestParam String layer) {
        policyService.remove(scope.writable(layer), id);
        return overview();
    }

    @PostMapping("/starter-rules")
    public ResponseEntity<SuccessResponse<GuardrailService.Overview>> addStarterRules(@RequestParam String layer) {
        policyService.addStarterRules(scope.writable(layer));
        return overview();
    }

    @PostMapping("/test")
    public ResponseEntity<SuccessResponse<GuardrailService.TestResult>> test(
            @RequestBody GuardrailService.TestRequest request) {
        return ok(guardrailService.test(scope.viewer(), request));
    }

    @GetMapping("/events")
    public ResponseEntity<SuccessResponse<GuardrailService.EventPage>> events(
            @RequestParam(required = false) String layer,
            @RequestParam(required = false) String ruleId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return ok(guardrailService.events(scope.viewer(), layer, ruleId, page, size));
    }

    @PostMapping("/events/{id}/false-positive")
    public ResponseEntity<SuccessResponse<GuardrailService.EventView>> falsePositive(@PathVariable Long id,
            @RequestBody Map<String, Boolean> body) {
        return ok(guardrailService.markFalsePositive(scope.viewer(), id, !Boolean.FALSE.equals(body.get("falsePositive"))));
    }

    private static <T> ResponseEntity<SuccessResponse<T>> ok(T data) {
        return ResponseEntity.ok(SuccessResponse.success(data));
    }
}
