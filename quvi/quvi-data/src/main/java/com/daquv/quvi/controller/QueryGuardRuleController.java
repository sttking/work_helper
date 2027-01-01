package com.daquv.quvi.controller;

import java.util.List;
import java.util.Map;

import com.daquv.quvi.config.filter.AuditLogFilter;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.service.audit.AuditTargetNamer;
import com.daquv.quvi.service.queryguard.QueryGuardRuleService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * DB Source 의 Guard Rule — Query Guard 화면의 Rules 탭과 확인 카드가 같은 이 길로 쓴다.
 *
 * <p>역할은 SecurityConfig 의 {@code /query-guard/**}(Universe Admin·System Admin)이고, 그 위에서 호출자가 선 Universe 가 묶은 DB Source
 * 만 다룬다 — 규칙은 그 DB Source 로 가는 모든 SQL 을 막을 수 있다.
 */
@RestController
@RequestMapping("/query-guard/rules")
@RequiredArgsConstructor
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardRuleController {

    private final QueryGuardRuleService service;
    private final UniverseScopeGuard scopeGuard;

    @GetMapping
    public ResponseEntity<SuccessResponse<List<Map<String, Object>>>> list(@RequestParam Long dbConnectionId) {
        scopeGuard.requireConnection(dbConnectionId);
        return ResponseEntity.ok(SuccessResponse.success(service.list(dbConnectionId)));
    }

    /** 규칙 글을 저장하지 않고 읽는다 — 저장될 글과 풀이에 쓸 갈래. DB Source 와 무관해 범위를 재지 않는다. */
    @GetMapping("/parse")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> parse(@RequestParam String condition) {
        return ResponseEntity.ok(SuccessResponse.success(QueryGuardRuleService.parse(condition)));
    }

    @GetMapping("/{ruleId}")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> get(@PathVariable Long ruleId) {
        scopeGuard.requireConnection(service.find(ruleId).getDbConnectionId());
        return ResponseEntity.ok(SuccessResponse.success(service.view(ruleId)));
    }

    /** body: {@code {dbConnectionId, name, condition, guidance?, enabled?}}. */
    @PostMapping
    public ResponseEntity<SuccessResponse<Map<String, Object>>> create(@RequestBody Map<String, Object> body) {
        Long connId = longOf(body.get("dbConnectionId"));
        scopeGuard.requireConnection(connId);
        Map<String, Object> created = service.create(connId, text(body.get("name")),
                text(body.get("condition")), text(body.get("guidance")), bool(body.get("enabled")));
        AuditLogFilter.markTarget(AuditTargetNamer.guardRuleTarget(text(created.get("name"))));
        return ResponseEntity.ok(SuccessResponse.success(created));
    }

    /** body 에 있는 칸만 바꾼다. */
    @PostMapping("/{ruleId}")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> update(@PathVariable Long ruleId,
                                                                       @RequestBody Map<String, Object> body) {
        scopeGuard.requireConnection(service.find(ruleId).getDbConnectionId());
        return ResponseEntity.ok(SuccessResponse.success(service.update(ruleId, text(body.get("name")),
                text(body.get("condition")), text(body.get("guidance")), bool(body.get("enabled")))));
    }

    @PostMapping("/{ruleId}/delete")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> delete(@PathVariable Long ruleId) {
        scopeGuard.requireConnection(service.find(ruleId).getDbConnectionId());
        service.delete(ruleId);
        return ResponseEntity.ok(SuccessResponse.success(Map.of("deleted", ruleId)));
    }

    /**
     * 저장하지 않고 판정해 본다. body: {@code {dbConnectionId, sql, name?, condition?, guidance?}} — condition 이 없으면 켜진 규칙 전부로.
     * 고객 DB 에 아무것도 보내지 않으므로 POST 여도 남는 것이 없다.
     */
    @PostMapping("/try")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> tryOn(@RequestBody Map<String, Object> body) {
        Long connId = longOf(body.get("dbConnectionId"));
        scopeGuard.requireConnection(connId);
        return ResponseEntity.ok(SuccessResponse.success(service.tryOn(connId, text(body.get("sql")),
                text(body.get("name")), text(body.get("condition")), text(body.get("guidance")))));
    }

    private static Long longOf(Object value) {
        if (value instanceof Number n) return n.longValue();
        if (value instanceof String s && !s.isBlank()) return Long.valueOf(s.strip());
        return null;
    }

    private static String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Boolean bool(Object value) {
        if (value instanceof Boolean b) return b;
        if (value instanceof String s && !s.isBlank()) return Boolean.valueOf(s.strip());
        return null;
    }
}
