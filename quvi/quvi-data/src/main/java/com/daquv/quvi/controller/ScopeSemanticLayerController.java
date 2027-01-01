package com.daquv.quvi.controller;

import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.sl.SlAccessRuleDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.SemanticAccessRuleService;
import com.daquv.quvi.service.sl.SlVersionService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 자기 Universe 의 semantic layer 를 <b>읽는</b> 표면. 로그인한 누구나 선다.
 *
 * <p><b>이 prefix 가 버는 것은 Universe 판정이 아니다</b> — 그건 운영자 표면도 같은
 * {@link UniverseScopeGuard} 로 이미 한다. 버는 것은 <b>목록이 손으로 골라진다</b>는 것이다:
 * 운영자 읽기가 하나 늘어도 여기 옮기지 않는 한 운영자가 아닌 사람에게 안 보인다. 같은 경로에서 메서드로
 * 갈랐다면(GET=누구나, POST=운영자) 새 운영자 GET 이 자동으로 열리고, 그 회귀의 증상은 정상
 * 동작이라 화면에서 안 보인다. 실제로 여기는 운영자 GET 의 부분집합이다 — 반출·스키마 대조처럼
 * 읽기지만 안 옮긴 것들이 있다.
 *
 * <p>계약 셋:
 * <ul>
 *   <li><b>요청이 Universe 를 지목하지 않는다</b> — {@code universeId} 를 받지 않고 신원에서 유도한다.
 *       받는 순간 게이트가 자기가 검사할 값을 피검사자에게서 받는 모양이 된다.
 *   <li><b>{@code versionId} 만 예외</b> — "어느 version 을 보는가" 는 실재하는 선택이라 선택
 *       파라미터로 받고, 주면 재고 안 주면 main 으로 푼다.
 *   <li><b>쓰기를 두지 않는다</b> — 편집은 역할 문턱이 걸린 {@link SemanticLayerController} 에 남는다.
 *       {@code ScopeSurfaceIsReadOnlyTest} 가 GET 외 매핑 = 0 을 강제한다.
 * </ul>
 *
 * <p>함정: 응답 타입은 운영자 표면과 같은 것을 쓴다. 운영자가 아닌 사람용으로 좁힌 DTO 를 만들면 실재하지
 * 않는 축(개인 단위)을 코드에만 흉내 내게 된다 — 보이는 내용은 운영자가 보는 것과 같다.
 */
@RestController
@RequestMapping("/scope/semantic-layer")
@RequiredArgsConstructor
public class ScopeSemanticLayerController {

    private final SemanticLayerService semanticLayerService;
    private final SemanticAccessRuleService semanticAccessRuleService;
    private final SlVersionService versionService;
    private final UniverseService universeService;
    private final UniverseScopeGuard scopeGuard;

    /** 화면이 처음 잡는 좌표 — 내가 선 Universe 와 그 main version. 이 표면에서 유일하게 축을 내주는 자리다. */
    @GetMapping("/overview")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> overview() {
        Long universeId = scopeGuard.requireOwnUniverseId();
        // main 이 아직 없어도 좌표는 낸다 — throwing 조회를 쓰면 화면이 자기가 선 Universe 조차 못 보인다.
        Optional<LayerVersion> main = versionService.findMainVersionForUniverse(universeId);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("universeId", universeId);
        body.put("universeName", universeService.nameOf(universeId));
        body.put("versionId", main.map(LayerVersion::getVersionId).orElse(null));
        return ResponseEntity.ok(SuccessResponse.success(body));
    }

    @GetMapping("/tables")
    public ResponseEntity<SuccessResponse<List<SemanticTable>>> getSemanticTables(
            @RequestParam(required = false) Long versionId) {
        return ResponseEntity.ok(SuccessResponse.success(
                semanticLayerService.getSemanticTables(resolveVersion(versionId))));
    }

    @GetMapping("/tables/{tableId}/columns")
    public ResponseEntity<SuccessResponse<List<SemanticColumn>>> getColumns(
            @PathVariable Long tableId,
            @RequestParam(required = false) Long versionId,
            @RequestParam(required = false) ColumnVisibility type) {
        Long resolved = resolveVersion(versionId);
        scopeGuard.requireTable(resolved, tableId);
        if (type != null) {
            return ResponseEntity.ok(SuccessResponse.success(
                    semanticLayerService.getColumnsByType(resolved, tableId, type)));
        }
        return ResponseEntity.ok(SuccessResponse.success(
                semanticLayerService.getColumns(resolved, tableId)));
    }

    @GetMapping("/columns")
    public ResponseEntity<SuccessResponse<List<SemanticColumn>>> getAllColumns(
            @RequestParam(required = false) Long versionId) {
        return ResponseEntity.ok(SuccessResponse.success(
                semanticLayerService.getAllColumns(resolveVersion(versionId))));
    }

    @GetMapping("/tables/{tableId}/access-rules")
    public ResponseEntity<SuccessResponse<SlAccessRuleDto>> getAccessRuleConfig(
            @PathVariable Long tableId,
            @RequestParam(required = false) Long versionId) {
        Long resolved = resolveVersion(versionId);
        scopeGuard.requireTable(resolved, tableId);
        return ResponseEntity.ok(SuccessResponse.success(
                semanticAccessRuleService.getConfig(resolved, tableId)));
    }

    /**
     * 이 Universe 가 행 권한을 쓰나. 화면이 권한 안내를 띄울지 정하는 값이라 규칙의 <b>존재</b>만
     * 답하고 내용은 답하지 않는다 — 규칙 본문은 위 semantic table 별 조회가 준다.
     */
    @GetMapping("/access-rules-in-use")
    public ResponseEntity<SuccessResponse<Boolean>> accessRulesInUse() {
        Long universeId = scopeGuard.requireOwnUniverseId();
        return ResponseEntity.ok(SuccessResponse.success(
                semanticAccessRuleService.hasRulesInUniverse(universeId)));
    }

    @GetMapping("/expressions")
    public ResponseEntity<SuccessResponse<List<SemanticExpression>>> getExpressions(
            @RequestParam(required = false) Long versionId) {
        return ResponseEntity.ok(SuccessResponse.success(
                semanticLayerService.getExpressions(resolveVersion(versionId))));
    }

    @GetMapping("/joins")
    public ResponseEntity<SuccessResponse<List<SemanticJoin>>> getJoins(
            @RequestParam(required = false) Long versionId) {
        return ResponseEntity.ok(SuccessResponse.success(
                semanticLayerService.getJoins(resolveVersion(versionId))));
    }

    /**
     * 준 version 은 재고, 안 준 version 은 자기 Universe 의 main 으로 푼다. 후자에 게이트를 안 거는 것이 아니라
     * 유도값 자체가 신원에서 나온다 — {@code requireOwnUniverseId} 가 축을 세우고 main 은 그 축의
     * 것이다.
     */
    private Long resolveVersion(Long versionId) {
        if (versionId != null) {
            scopeGuard.requireVersion(versionId);
            return versionId;
        }
        Long universeId = scopeGuard.requireOwnUniverseId();
        return versionService.getMainVersionForUniverse(universeId).getVersionId();
    }
}
