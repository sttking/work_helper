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
import com.daquv.quvi.dto.columnprofile.ColumnProfileSummaryDto;
import com.daquv.quvi.dto.columnprofile.ColumnProfileValuePageDto;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.decoding.DecodingRuleTargetDto;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.columnprofile.ColumnProfileCollectionService;
import com.daquv.quvi.service.columnprofile.ColumnProfileQueryService;
import com.daquv.quvi.service.columnprofile.ColumnProfileTargets.Location;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.universe.UniverseScopeGuard;

import lombok.RequiredArgsConstructor;

/**
 * Column Profile — 규칙이 요구하는 column 의 관측과 지금 수집.
 *
 * <p>profile 은 version 의 행이 아니라 Universe 가 함께 쓰는 관측이다. 목록은 그 version 의 규칙으로 엮어 내고, 수집은 어느
 * version(active main 포함)의 규칙에서든 된다.
 */
@RestController
@RequestMapping("/semantic-layer/column-profiles")
@RequiredArgsConstructor
public class ColumnProfileController {

    private final ColumnProfileQueryService queryService;
    private final ColumnProfileCollectionService collectionService;
    private final UniverseScopeGuard scopeGuard;
    private final ContextVersionResolver contextVersionResolver;

    @GetMapping
    public ResponseEntity<SuccessResponse<List<ColumnProfileSummaryDto>>> list(
            @RequestParam(required = false) Long universeId,
            @RequestParam(required = false) Long versionId) {
        // 수집 상태는 Decoding Rule 목록의 한 칸이라 그 목록과 같은 사람(Auditor 포함)이 읽는다 — 값은 아래 문이 따로 잰다.
        AuthContext.requireCurationReader();
        return ResponseEntity.ok(SuccessResponse.success(queryService.summaries(readVersion(universeId, versionId))));
    }

    @GetMapping("/{profileId}/values")
    public ResponseEntity<SuccessResponse<ColumnProfileValuePageDto>> values(@PathVariable Long profileId,
            @RequestParam(required = false) String query,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "100") int size) {
        requireReader();
        scopeGuard.requireUniverse(queryService.universeIdOfProfile(profileId));
        return ResponseEntity.ok(SuccessResponse.success(
                queryService.values(profileId, query, page, size, AuthContext.getCurrentUserId())));
    }

    /** 그 규칙이 요구하는 profile 을 지금 수집한다. 실패해도 200 — 실패는 돌려주는 줄의 수집 상태에 실린다. */
    @PostMapping("/collect")
    public ResponseEntity<SuccessResponse<ColumnProfileSummaryDto>> collect(@RequestParam Long ruleId) {
        requireCollector();
        scopeGuard.requireVersion(queryService.versionIdOfRule(ruleId));
        collectionService.collect(ruleId);
        return ResponseEntity.ok(SuccessResponse.success(queryService.summary(ruleId)));
    }

    /**
     * 아직 저장하지 않은 규칙이 지목할 column 의 줄. Operator 는 {@code ruleId} 를 주면 그 규칙의 것(편집 중 target 만 바꿀 때),
     * 아니면 요청자다 — 새 규칙은 저장하는 사람이 맡는다. version 이 비면 요청자의 Universe 의 active main 이다.
     */
    @GetMapping("/draft")
    public ResponseEntity<SuccessResponse<ColumnProfileSummaryDto>> draft(
            @RequestParam(required = false) Long versionId, @RequestParam(required = false) Long ruleId,
            @RequestParam Long universeSourceId, @RequestParam(required = false) String dbName,
            @RequestParam(required = false) String schemaName, @RequestParam String tableName,
            @RequestParam String columnName) {
        requireReader();
        Long version = readVersion(null, versionId);
        Location location = Location.of(universeSourceId, dbName, schemaName, tableName, columnName);
        return ResponseEntity.ok(SuccessResponse.success(
                queryService.draftSummary(version, location, draftOperator(version, ruleId))));
    }

    /** 아직 저장하지 않은 규칙이 지목할 column 을 지금 수집한다. 실패해도 200 — 실패는 돌려주는 줄의 수집 상태에 실린다. */
    @PostMapping("/draft/collect")
    public ResponseEntity<SuccessResponse<ColumnProfileSummaryDto>> collectDraft(
            @RequestParam(required = false) Long versionId, @RequestParam(required = false) Long ruleId,
            @RequestBody DecodingRuleTargetDto target) {
        requireCollector();
        Long version = readVersion(null, versionId);
        if (target == null || target.universeSourceId() == null || target.tableName() == null || target.columnName() == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "수집할 column 을 고르세요.");
        }
        Location location = Location.of(target.universeSourceId(), target.dbName(), target.schemaName(),
                target.tableName(), target.columnName());
        String operator = draftOperator(version, ruleId);
        collectionService.collectDraft(version, location, operator);
        return ResponseEntity.ok(SuccessResponse.success(queryService.draftSummary(version, location, operator)));
    }

    // 다른 사람의 권한으로 모으는 것은 그 사람이 Operator 인 규칙이 이미 있을 때뿐이다 — 저장된 규칙의 지금 수집과 같은 문.
    private String draftOperator(Long versionId, Long ruleId) {
        if (ruleId == null) return AuthContext.getCurrentUserId();
        if (!versionId.equals(queryService.versionIdOfRule(ruleId))) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "그 Decoding Rule 은 이 Version 에 없습니다: " + ruleId);
        }
        return queryService.operatorOfRule(ruleId);
    }

    /** 읽을 version — 명시가 없으면 그 Universe(없으면 요청자의 Universe)의 active main. */
    private Long readVersion(Long universeId, Long versionId) {
        if (universeId != null) {
            scopeGuard.requireUniverse(universeId);
        }
        Long resolved = versionId != null ? versionId
                : universeId != null ? contextVersionResolver.mainOf(universeId)
                : contextVersionResolver.currentMain();
        scopeGuard.requireVersion(resolved);
        return resolved;
    }

    // 규칙은 Semantic Layer 화면과 같은 사람이 들어온다.
    private static void requireReader() {
        if (!AuthContext.hasUniverseAdminAccess()) {
            AuthContext.requireAnyRole(QuviRole.SL_EDITOR);
        }
    }

    // 사람이 누르는 수집은 PR 을 거치지 않고 active main 이 읽는 값을 바로 바꾼다 — 혼자 main 을 바꿀 수 있는 역할만 연다.
    private static void requireCollector() {
        AuthContext.requireAnyRole(QuviRole.SL_MAINTAINER);
    }
}
