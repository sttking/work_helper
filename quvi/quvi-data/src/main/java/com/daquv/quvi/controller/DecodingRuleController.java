package com.daquv.quvi.controller;

import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.decoding.DecodingRuleCandidateColumnDto;
import com.daquv.quvi.dto.decoding.DecodingRuleDto;
import com.daquv.quvi.service.decoding.DecodingRulePayloadSource;
import com.daquv.quvi.service.decoding.DecodingRuleService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.universe.UniverseScopeGuard;

import lombok.RequiredArgsConstructor;

/**
 * Decoding Rule 편집 — 규칙은 version 마다 산다. 읽기는 {@code versionId}(없으면 그 Universe 의 active main)를, 쓰기는
 * branch 를 좌표로 받고, 비워 보낸 쓰기는 active main 으로 풀려 거부된다. 규칙 id 로 들어오는 요청의 version 은 그 행이 말한다.
 */
@RestController
@RequestMapping("/semantic-layer/decoding-rules")
@RequiredArgsConstructor
public class DecodingRuleController {

    private final DecodingRuleService ruleService;
    private final DecodingRulePayloadSource payloadSource;
    private final UniverseScopeGuard scopeGuard;
    private final ContextVersionResolver contextVersionResolver;

    @GetMapping
    public ResponseEntity<SuccessResponse<List<DecodingRuleDto>>> list(
            @RequestParam(required = false) Long universeId,
            @RequestParam(required = false) Long versionId) {
        AuthContext.requireCurationReader();
        Long resolved = readVersion(universeId, versionId);
        List<DecodingRuleDto> rules = ruleService.list(resolved);
        DecodingRulePayloadSource.Selection selection = payloadSource.withoutValues(resolved);
        rules.forEach(r -> {
            DecodingRulePayloadSource.LeaveOut reason = selection.leftOut().get(r.getId());
            r.setLeftOut(reason == null ? null : reason.name());
            r.setSentStrength(selection.sentStrengthIfDifferent(r.getId(), r.getParams()));
        });
        return ResponseEntity.ok(SuccessResponse.success(rules));
    }

    @PostMapping
    public ResponseEntity<SuccessResponse<DecodingRuleDto>> create(@RequestBody DecodingRuleDto dto,
            @RequestParam(required = false) Long universeId,
            @RequestParam(required = false) Long versionId) {
        requireWriter();
        requireOwnUniverse(dto.getUniverseId());
        Long target = writeVersion(universeId, versionId);
        return ResponseEntity.ok(SuccessResponse.success(
                ruleService.create(AuthContext.getCurrentUserId(), dto, target)));
    }

    @PostMapping("/{ruleId}")
    public ResponseEntity<SuccessResponse<DecodingRuleDto>> update(@PathVariable Long ruleId,
            @RequestBody DecodingRuleDto dto) {
        requireWriter();
        requireOwnRule(ruleId);
        return ResponseEntity.ok(SuccessResponse.success(
                ruleService.update(AuthContext.getCurrentUserId(), ruleId, dto)));
    }

    @PostMapping("/{ruleId}/delete")
    public ResponseEntity<SuccessResponse<Void>> delete(@PathVariable Long ruleId) {
        requireWriter();
        requireOwnRule(ruleId);
        ruleService.delete(ruleId);
        return ResponseEntity.ok(SuccessResponse.success(null));
    }

    /** target 후보 — 사람이 semantic column 이름을 외워 타이핑하지 않게 한다. */
    @GetMapping("/candidate-columns")
    public ResponseEntity<SuccessResponse<List<DecodingRuleCandidateColumnDto>>> candidateColumns(
            @RequestParam(required = false) Long versionId) {
        AuthContext.requireCurationReader();
        Long resolved = versionId != null ? versionId
                : ruleService.resolveMainVersionId(ruleService.resolveUniverseIdByUser(AuthContext.getCurrentUserId()));
        scopeGuard.requireVersion(resolved);
        return ResponseEntity.ok(SuccessResponse.success(ruleService.candidateColumns(resolved)));
    }

    private Long readVersion(Long universeId, Long versionId) {
        requireOwnUniverse(universeId);
        Long resolved = versionId != null ? versionId
                : ruleService.resolveMainVersionId(universeId != null ? universeId
                        : ruleService.resolveUniverseIdByUser(AuthContext.getCurrentUserId()));
        scopeGuard.requireVersion(resolved);
        return resolved;
    }

    // 비면 active main 으로 풀리고 service 의 쓰기 게이트가 그것을 거부한다 — 여기서 branch 를 대신 골라 주지 않는다.
    private Long writeVersion(Long universeId, Long versionId) {
        requireOwnUniverse(universeId);
        Long resolved = versionId != null ? versionId
                : universeId != null ? ruleService.resolveMainVersionId(universeId)
                : contextVersionResolver.resolve(null);
        scopeGuard.requireVersion(resolved);
        return resolved;
    }

    // 읽기는 Agent 화면에 드는 사람(curation reader, Auditor 포함)이고 쓰기는 이 문 뒤에서 service 의 쓰기 게이트가 Editor 를
    // 다시 잰다(VersionWriteGuard). 여기서 운영자를 요구하면 Editor 가 자기 Branch 를 못 고친다.
    private static void requireWriter() {
        if (!AuthContext.hasUniverseAdminAccess()) {
            AuthContext.requireAnyRole(QuviRole.SL_EDITOR);
        }
    }

    private void requireOwnUniverse(Long universeId) {
        if (universeId != null) {
            scopeGuard.requireUniverse(universeId);
        }
    }

    private void requireOwnRule(Long ruleId) {
        scopeGuard.requireVersion(ruleService.versionIdOfRule(ruleId));
    }
}
