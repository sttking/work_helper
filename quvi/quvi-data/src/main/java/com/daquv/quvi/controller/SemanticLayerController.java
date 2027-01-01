package com.daquv.quvi.controller;

import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.sl.CascadeDeletePreviewDto;
import com.daquv.quvi.dto.sl.ManifestForSqlRequest;
import com.daquv.quvi.dto.sl.ManifestForSqlResponse;
import com.daquv.quvi.dto.sl.SlBulkColumnStatusDto;
import com.daquv.quvi.dto.sl.SlColumnDto;
import com.daquv.quvi.dto.sl.SlImportPreviewDto;
import com.daquv.quvi.dto.sl.SlImportRequest;
import com.daquv.quvi.dto.sl.SlDdlImportPreviewDto;
import com.daquv.quvi.dto.sl.SlDdlImportRequest;
import com.daquv.quvi.dto.sl.SlImportResultDto;
import com.daquv.quvi.dto.sl.SlJoinDto;
import com.daquv.quvi.dto.sl.SlSourceCommentsDto;
import com.daquv.quvi.dto.sl.SlExpressionDto;
import com.daquv.quvi.dto.sl.SlTableDto;
import com.daquv.quvi.dto.sl.SlAccessRuleDto;
import com.daquv.quvi.dto.sl.SlAccessRulePreviewDto;
import com.daquv.quvi.dto.sl.SlEncPreviewRequest;
import com.daquv.quvi.dto.sl.ReferenceGraphDto;
import com.daquv.quvi.dto.sl.SchemaSyncResult;
import com.daquv.quvi.dto.sl.SemanticContextListDto;
import com.daquv.quvi.dto.sl.SavedWithCitationWarnings;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.dto.sl.TableColumnDto;
import com.daquv.quvi.service.sql.mask.MaskFormatPreviewService;
import com.daquv.quvi.service.sql.mask.MaskPolicyFallbackService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.sl.ExportScope;
import com.daquv.quvi.service.sl.ManifestForSqlService;
import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.service.sl.io.SlImportService;
import com.daquv.quvi.service.sl.io.SlDdlImportService;
import com.daquv.quvi.service.sl.SlPayloadSourceResolver;
import com.daquv.quvi.service.sl.manifest.SchemaSyncService;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.SavedTextCitationWarnings;
import com.daquv.quvi.service.sl.expr.ExprComments;
import com.daquv.quvi.service.sl.SemanticAccessRuleService;
import com.daquv.quvi.service.sl.SemanticContextQueryService;
import com.daquv.quvi.service.sl.SemanticEncPreviewService;
import com.daquv.quvi.service.sl.SlValidationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

@RestController
@RequestMapping("/semantic-layer")
@RequiredArgsConstructor
public class SemanticLayerController {

    private final SemanticLayerService semanticLayerService;
    private final SemanticAccessRuleService semanticAccessRuleService;
    private final SemanticEncPreviewService encPreviewService;
    private final SlImportService importService;
    private final SlDdlImportService ddlImportService;
    private final SlExportImportService exportImportService;
    private final SlValidationService validationService;
    private final SchemaSyncService schemaSyncService;
    private final ManifestForSqlService manifestForSqlService;
    private final SlPayloadSourceResolver payloadSourceResolver;
    private final UniverseScopeGuard scopeGuard;
    private final MaskFormatPreviewService maskFormatPreviewService;
    private final MaskPolicyFallbackService maskPolicyFallbackService;
    private final SemanticContextQueryService semanticContextQueryService;
    private final SavedTextCitationWarnings citationWarnings;

    // ===== Manifest for SQL =====

    /**
     * 주어진 SQL 과 관련된 semantic layer subset 을 반환한다 (예: 실행 실패한 SQL 을 수정하려는
     * 클라이언트가 "관련 Semantic Layer 만" 요청). dbConnection / version / dialect 는 서버가 인증
     * user 로부터 해소한다. scope: MINIMAL(기본, 참조 semantic table) / RELATED(+1-hop join 이웃 +catalog 요약) / FULL.
     */
    @PostMapping("/manifest-for-sql")
    public ResponseEntity<SuccessResponse<ManifestForSqlResponse>> manifestForSql(
            @Valid @RequestBody ManifestForSqlRequest request) {
        String userId = AuthContext.getCurrentUserId();
        return ResponseEntity.ok(SuccessResponse.success(manifestForSqlService.build(userId, request)));
    }

    // ===== Reference graph =====

    @GetMapping("/reference-graph")
    public ResponseEntity<SuccessResponse<ReferenceGraphDto>> getReferenceGraph(
            @RequestParam Long versionId) {
        scopeGuard.requireVersion(versionId);
        return ResponseEntity.ok(SuccessResponse.success(semanticLayerService.getReferenceGraph(versionId)));
    }

    // ===== Semantic Context =====

    @GetMapping("/semantic-context")
    public ResponseEntity<SuccessResponse<SemanticContextListDto>> getSemanticContext(
            @RequestParam Long versionId) {
        scopeGuard.requireVersion(versionId);
        return ResponseEntity.ok(SuccessResponse.success(semanticContextQueryService.list(versionId)));
    }

    // ===== Schema sync =====

    /**
     * 계약: {@code connectionId} 는 받아도 쓰지 않는다. 대조 상대는 각 semantic table 의 소스에서 나오므로
     * 이 파라미터가 정할 것이 없고, 아직 옛 admin 이 붙어 있는 배포에서 400 이 나지 않도록 받아만 둔다.
     */
    @GetMapping("/schema-sync")
    public ResponseEntity<SuccessResponse<SchemaSyncResult>> schemaSyncCheck(
            @RequestParam Long versionId,
            @RequestParam(required = false) Long connectionId) {
        scopeGuard.requireVersion(versionId);
        return ResponseEntity.ok(SuccessResponse.success(schemaSyncService.syncCheck(versionId)));
    }

    // ===== Import =====

    @PostMapping("/import/preview")
    public ResponseEntity<SuccessResponse<SlImportPreviewDto>> previewImport(
            @RequestParam Long versionId,
            @Valid @RequestBody SlImportRequest request) {
        scopeGuard.requireVersion(versionId);
        return ResponseEntity.ok(SuccessResponse.success(importService.previewImport(versionId, request)));
    }

    @PostMapping("/import")
    public ResponseEntity<SuccessResponse<SlImportResultDto>> importFromDb(
            @RequestParam Long versionId,
            @Valid @RequestBody SlImportRequest request) {
        scopeGuard.requireVersion(versionId);
        return ResponseEntity.ok(SuccessResponse.success(
                withIntroducedIssues(versionId, () -> importService.importFromDb(versionId, request))));
    }

    @PostMapping("/import/ddl/preview")
    public ResponseEntity<SuccessResponse<SlDdlImportPreviewDto>> previewDdlImport(
            @RequestParam Long versionId,
            @Valid @RequestBody SlDdlImportRequest request) {
        scopeGuard.requireVersion(versionId);
        return ResponseEntity.ok(SuccessResponse.success(ddlImportService.preview(versionId, request)));
    }

    @PostMapping("/import/ddl")
    public ResponseEntity<SuccessResponse<SlImportResultDto>> importDdl(
            @RequestParam Long versionId,
            @Valid @RequestBody SlDdlImportRequest request) {
        scopeGuard.requireVersion(versionId);
        return ResponseEntity.ok(SuccessResponse.success(
                withIntroducedIssues(versionId, () -> ddlImportService.importDdl(versionId, request))));
    }

    // 화면과 가져오기 카드가 함께 이 길로 들인다 — 저장 관문을 지나지 않고 든 것을 둘 다 결과로 받는다. 검증은 import
    // 트랜잭션 밖 앞뒤에서 돈다: 안에 두면 version 전체를 두 번 검증하는 만큼 쓰기 트랜잭션이 길어진다.
    private SlImportResultDto withIntroducedIssues(Long versionId, Supplier<SlImportResultDto> runImport) {
        SlValidationService.Baseline before = validationService.baseline(versionId);
        SlImportResultDto result = runImport.get();
        result.setNewValidationIssues(validationService.introducedSince(before, versionId));
        return result;
    }

    // ===== Semantic Table CRUD =====

    @GetMapping("/tables")
    public ResponseEntity<SuccessResponse<List<SemanticTable>>> getSemanticTables(
            @RequestParam Long versionId) {
        scopeGuard.requireVersion(versionId);
        return ResponseEntity.ok(SuccessResponse.success(semanticLayerService.getSemanticTables(versionId)));
    }

    @PostMapping("/tables")
    public ResponseEntity<SuccessResponse<SemanticTable>> createTable(
            @RequestParam Long versionId,
            @Valid @RequestBody SlTableDto dto) {
        scopeGuard.requireVersion(versionId);
        return ResponseEntity.ok(SuccessResponse.success(semanticLayerService.createTable(versionId, dto)));
    }

    @PostMapping("/tables/{id}")
    public ResponseEntity<SuccessResponse<Object>> updateTable(
            @PathVariable Long id,
            @RequestParam Long versionId,
            @RequestBody SlTableDto dto,
            @RequestParam(defaultValue = "false") boolean cascade) {
        scopeGuard.requireTable(versionId, id);
        String before = citationWarnings.tableDescription(versionId, id);
        Object outcome = semanticLayerService.updateTable(versionId, id, dto, cascade);
        if (!(outcome instanceof SemanticTable saved)) return ResponseEntity.ok(SuccessResponse.success(outcome));
        return ResponseEntity.ok(SuccessResponse.success(new SavedWithCitationWarnings<>(saved,
                citationWarnings.of(versionId, before, saved.getDescription(), null))));
    }

    @PostMapping("/tables/{id}/delete")
    public ResponseEntity<SuccessResponse<CascadeDeletePreviewDto>> deleteTable(
            @PathVariable Long id,
            @RequestParam Long versionId,
            @RequestParam(defaultValue = "false") boolean cascade) {
        scopeGuard.requireTable(versionId, id);
        CascadeDeletePreviewDto preview = semanticLayerService.deleteTable(versionId, id, cascade);
        return ResponseEntity.ok(SuccessResponse.success(preview));
    }

    @GetMapping("/tables/{tableId}/physical-columns")
    public ResponseEntity<SuccessResponse<List<TableColumnDto>>> getPhysicalColumns(
            @PathVariable Long tableId,
            @RequestParam Long versionId) {
        scopeGuard.requireTable(versionId, tableId);
        return ResponseEntity.ok(SuccessResponse.success(
                semanticLayerService.getPhysicalColumns(versionId, tableId)));
    }

    @GetMapping("/tables/{tableId}/source-comments")
    public ResponseEntity<SuccessResponse<SlSourceCommentsDto>> getSourceComments(
            @PathVariable Long tableId,
            @RequestParam Long versionId) {
        scopeGuard.requireTable(versionId, tableId);
        return ResponseEntity.ok(SuccessResponse.success(
                semanticLayerService.getSourceComments(versionId, tableId)));
    }

    // ===== RLS(행/열 권한 모양) =====

    /** semantic table 의 Access Rule 목록 조회 (규칙 1개 = {type, enforcement, expression}). */
    @GetMapping("/tables/{tableId}/access-rules")
    public ResponseEntity<SuccessResponse<SlAccessRuleDto>> getAccessRuleConfig(
            @PathVariable Long tableId,
            @RequestParam Long versionId) {
        scopeGuard.requireTable(versionId, tableId);
        return ResponseEntity.ok(SuccessResponse.success(
                semanticAccessRuleService.getConfig(versionId, tableId)));
    }

    /** semantic table 의 Access Rule 저장(full-replace). 빈 규칙 리스트면 전체 삭제. 컬럼 검증 실패 시 거부. */
    @PostMapping("/tables/{tableId}/access-rules")
    public ResponseEntity<SuccessResponse<SlAccessRuleDto>> saveAccessRuleConfig(
            @PathVariable Long tableId,
            @RequestParam Long versionId,
            @RequestBody SlAccessRuleDto config) {
        scopeGuard.requireTable(versionId, tableId);
        return ResponseEntity.ok(SuccessResponse.success(
                semanticAccessRuleService.saveConfig(versionId, tableId, config)));
    }

    /**
     * 권한 셰이핑 미리보기 — 현재 폼값(미저장)을 요청의 SQL 들에, 비어 있으면 매칭 gold SQL 들에
     * 적용한 결과. 셰이핑만 하고 실행·저장은 하지 않는다.
     */
    @PostMapping("/tables/{tableId}/access-rules/preview")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> previewAccessRules(
            @PathVariable Long tableId,
            @RequestParam Long versionId,
            @RequestBody SlAccessRulePreviewDto request) {
        scopeGuard.requireTable(versionId, tableId);
        return ResponseEntity.ok(SuccessResponse.success(semanticAccessRuleService.preview(
                versionId, tableId, request.getRules(), request.getSqls(), request.getEvalProfile())));
    }

    /** 암호화 컬럼 미리보기 — 저장된 정책명 기준으로 감싼 SQL 과 게이트웨이 요청 JSON. 실행하지 않는다. */
    @PostMapping("/tables/{tableId}/enc/preview")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> previewEnc(
            @PathVariable Long tableId,
            @RequestParam Long versionId,
            @RequestBody(required = false) SlEncPreviewRequest request) {
        scopeGuard.requireTable(versionId, tableId);
        return ResponseEntity.ok(SuccessResponse.success(encPreviewService.preview(
                versionId, tableId, request != null ? request.getSql() : null)));
    }

    // ===== Semantic Column CRUD =====

    /**
     * 이 배포에서 semantic column 의 Masking 을 Hide from everyone 으로 올릴 수 있는가 — 편집 화면이 그 선택지를
     * 뺄지 정한다. 판정의 정본은 저장 경로({@code updateColumn})이고 이건 미리 알려 주는 창구다.
     */
    @GetMapping("/masking-capability")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> getMaskingCapability() {
        return ResponseEntity.ok(SuccessResponse.success(
                Map.of("atRestKeyPresent", semanticLayerService.maskingAvailable())));
    }

    /** Masking Format 목록 — 편집 화면이 "고쳐 쓰기" 할 때 그 방식의 규칙으로 칸을 채운다. */
    @GetMapping("/mask-formats")
    public ResponseEntity<SuccessResponse<List<Map<String, Object>>>> getMaskFormats() {
        return ResponseEntity.ok(SuccessResponse.success(maskFormatPreviewService.presets()));
    }

    /**
     * 적고 있는 Masking Format 을 예시 값에 돌려 본다. body: {@code {"format": 저장 형태 또는 규칙 객체, "values": [..]}}.
     * 아무것도 저장하지 않는다.
     */
    @PostMapping("/mask-formats/preview")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> previewMaskFormat(
            @RequestBody Map<String, Object> body) {
        Object values = body.get("values");
        List<String> list = new ArrayList<>();
        if (values instanceof List<?> raw) {
            for (Object v : raw) {
                list.add(v == null ? "" : String.valueOf(v));
            }
        }
        return ResponseEntity.ok(SuccessResponse.success(
                maskFormatPreviewService.preview(body.get("format"), list)));
    }

    /** Fallback Policy Name — 이 version 의 Universe 가 묶은 DB Source 자리마다 {@code {universeSourceId, name}}. */
    @GetMapping("/mask-policy-fallback")
    public ResponseEntity<SuccessResponse<List<Map<String, Object>>>> getMaskPolicyFallback(
            @RequestParam Long versionId) {
        scopeGuard.requireVersion(versionId);
        return ResponseEntity.ok(SuccessResponse.success(maskPolicyFallbackService.readForVersion(versionId)));
    }

    /** body: {@code {"name": "..."}}. 빈 값이면 지운다. */
    @PostMapping("/mask-policy-fallback")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> updateMaskPolicyFallback(
            @RequestParam Long versionId, @RequestParam Long universeSourceId,
            @RequestBody Map<String, Object> body) {
        scopeGuard.requireVersion(versionId);
        Object raw = body == null ? null : body.get("name");
        Map<String, Object> out = new HashMap<>();
        out.put("universeSourceId", universeSourceId);
        out.put("name", maskPolicyFallbackService.writeForVersion(versionId, universeSourceId,
                raw == null ? null : String.valueOf(raw)));
        return ResponseEntity.ok(SuccessResponse.success(out));
    }

    @GetMapping("/tables/{tableId}/columns")
    public ResponseEntity<SuccessResponse<List<SemanticColumn>>> getColumns(
            @PathVariable Long tableId,
            @RequestParam Long versionId,
            @RequestParam(required = false) ColumnVisibility type) {
        scopeGuard.requireTable(versionId, tableId);
        if (type != null) {
            return ResponseEntity.ok(SuccessResponse.success(
                    semanticLayerService.getColumnsByType(versionId, tableId, type)));
        }
        return ResponseEntity.ok(SuccessResponse.success(
                semanticLayerService.getColumns(versionId, tableId)));
    }

    @GetMapping("/columns")
    public ResponseEntity<SuccessResponse<List<SemanticColumn>>> getAllColumns(
            @RequestParam Long versionId) {
        scopeGuard.requireVersion(versionId);
        return ResponseEntity.ok(SuccessResponse.success(semanticLayerService.getAllColumns(versionId)));
    }

    @PostMapping("/columns/{id}")
    public ResponseEntity<SuccessResponse<Object>> updateColumn(
            @PathVariable Long id,
            @RequestParam Long versionId,
            @RequestBody SlColumnDto dto,
            @RequestParam(defaultValue = "false") boolean cascade) {
        scopeGuard.requireColumn(versionId, id);
        String before = citationWarnings.columnDescription(versionId, id);
        SemanticLayerService.ColumnUpdate outcome = semanticLayerService.updateColumn(versionId, id, dto, cascade);
        if (!(outcome instanceof SemanticLayerService.ColumnSaved columnSaved)) {
            return ResponseEntity.ok(SuccessResponse.success(outcome.responseBody()));
        }
        SemanticColumn saved = columnSaved.column();
        // 설명을 싣지 않은 저장(null)은 설명을 그대로 둔다 — 저장된 글은 저장 전 글이다
        String savedDescription = dto.getDescription() == null ? before : saved.getDescription();
        return ResponseEntity.ok(SuccessResponse.success(new SavedWithCitationWarnings<>(saved,
                citationWarnings.of(versionId, before, savedDescription, saved.getColumnId()))));
    }

    /**
     * 한 semantic table 안의 column 여럿을 질의 표면에 올리거나 내린다 — import 직후 범위를 좁히는 작업이
     * 단건 편집으로는 수백 번이 되기 때문이다.
     */
    @PostMapping("/tables/{tableId}/columns/bulk-status")
    public ResponseEntity<SuccessResponse<Object>> bulkSetColumnStatus(
            @PathVariable Long tableId,
            @RequestParam Long versionId,
            @Valid @RequestBody SlBulkColumnStatusDto dto,
            @RequestParam(defaultValue = "false") boolean cascade) {
        scopeGuard.requireTable(versionId, tableId);
        return ResponseEntity.ok(SuccessResponse.success(semanticLayerService.setColumnStatuses(
                versionId, tableId, dto.getColumnIds(), dto.getVisibility(), cascade)));
    }

    @PostMapping("/columns/{id}/delete")
    public ResponseEntity<SuccessResponse<CascadeDeletePreviewDto>> deleteColumn(
            @PathVariable Long id,
            @RequestParam Long versionId,
            @RequestParam(defaultValue = "false") boolean cascade) {
        scopeGuard.requireColumn(versionId, id);
        CascadeDeletePreviewDto preview = semanticLayerService.deleteColumn(versionId, id, cascade);
        return ResponseEntity.ok(SuccessResponse.success(preview));
    }

    // ===== Expression CRUD =====

    @GetMapping("/expressions")
    public ResponseEntity<SuccessResponse<List<SemanticExpression>>> getExpressions(
            @RequestParam Long versionId) {
        scopeGuard.requireVersion(versionId);
        return ResponseEntity.ok(SuccessResponse.success(semanticLayerService.getExpressions(versionId)));
    }

    @PostMapping("/expressions")
    public ResponseEntity<SuccessResponse<SavedWithCitationWarnings<SemanticExpression>>> createExpression(
            @RequestParam Long versionId,
            @Valid @RequestBody SlExpressionDto dto) {
        scopeGuard.requireVersion(versionId);
        SemanticExpression saved = semanticLayerService.createExpression(versionId, dto);
        return ResponseEntity.ok(SuccessResponse.success(new SavedWithCitationWarnings<>(saved,
                citationWarnings.of(versionId, null, ExprComments.text(saved.getExpr()), null))));
    }

    @PostMapping("/expressions/{id}")
    public ResponseEntity<SuccessResponse<SavedWithCitationWarnings<SemanticExpression>>> updateExpression(
            @PathVariable Long id,
            @RequestParam Long versionId,
            @RequestBody SlExpressionDto dto) {
        scopeGuard.requireExpression(versionId, id);
        String before = citationWarnings.expressionComment(versionId, id);
        SemanticExpression saved = semanticLayerService.updateExpression(versionId, id, dto);
        return ResponseEntity.ok(SuccessResponse.success(new SavedWithCitationWarnings<>(saved,
                citationWarnings.of(versionId, before, ExprComments.text(saved.getExpr()), null))));
    }

    @PostMapping("/expressions/{id}/delete")
    public ResponseEntity<SuccessResponse<CascadeDeletePreviewDto>> deleteExpression(
            @PathVariable Long id,
            @RequestParam Long versionId,
            @RequestParam(defaultValue = "false") boolean cascade) {
        scopeGuard.requireExpression(versionId, id);
        CascadeDeletePreviewDto preview = semanticLayerService.deleteExpression(versionId, id, cascade);
        return ResponseEntity.ok(SuccessResponse.success(preview));
    }

    // ===== Join CRUD =====

    @GetMapping("/joins")
    public ResponseEntity<SuccessResponse<List<SemanticJoin>>> getJoins(
            @RequestParam Long versionId) {
        scopeGuard.requireVersion(versionId);
        return ResponseEntity.ok(SuccessResponse.success(semanticLayerService.getJoins(versionId)));
    }

    @PostMapping("/joins")
    public ResponseEntity<SuccessResponse<SavedWithCitationWarnings<SemanticJoin>>> createJoin(
            @RequestParam Long versionId,
            @Valid @RequestBody SlJoinDto dto) {
        scopeGuard.requireVersion(versionId);
        SemanticJoin saved = semanticLayerService.createJoin(versionId, dto);
        return ResponseEntity.ok(SuccessResponse.success(new SavedWithCitationWarnings<>(saved,
                citationWarnings.of(versionId, null, ExprComments.text(saved.getExpr()), null))));
    }

    @PostMapping("/joins/{id}")
    public ResponseEntity<SuccessResponse<SavedWithCitationWarnings<SemanticJoin>>> updateJoin(
            @PathVariable Long id,
            @RequestParam Long versionId,
            @RequestBody SlJoinDto dto) {
        scopeGuard.requireJoin(versionId, id);
        String before = citationWarnings.joinComment(versionId, id);
        SemanticJoin saved = semanticLayerService.updateJoin(versionId, id, dto);
        return ResponseEntity.ok(SuccessResponse.success(new SavedWithCitationWarnings<>(saved,
                citationWarnings.of(versionId, before, ExprComments.text(saved.getExpr()), null))));
    }

    @PostMapping("/joins/{id}/delete")
    public ResponseEntity<SuccessResponse<Void>> deleteJoin(
            @PathVariable Long id,
            @RequestParam Long versionId) {
        scopeGuard.requireJoin(versionId, id);
        semanticLayerService.deleteJoin(versionId, id);
        return ResponseEntity.ok(SuccessResponse.success());
    }

    // ===== Export / Import Layer =====

    @GetMapping("/export")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> exportVersion(
            @RequestParam Long versionId,
            @RequestParam(defaultValue = "ALL") ExportScope scope) {
        scopeGuard.requireVersion(versionId);
        return ResponseEntity.ok(SuccessResponse.success(exportImportService.exportVersion(versionId, scope)));
    }

    @GetMapping("/import-template")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> getImportTemplate() {
        return ResponseEntity.ok(SuccessResponse.success(exportImportService.getImportTemplate()));
    }

    /**
     * 가져오기 화면이 소스 짝짓기 칸을 그리려고 읽는다 — 아무것도 쓰지 않는다.
     *
     * <p>좌표가 그대로 맞는 소스는 {@code universeSourceId} 가 채워져 나오고, 나머지는 비어 나온다.
     * 비어 나온 줄을 운영자가 고른 뒤 그 짝을 {@code sourceMapping} 으로 실어 import 를 부른다.
     */
    @PostMapping("/import-sources")
    public ResponseEntity<SuccessResponse<List<SlPayloadSourceResolver.SourceProposal>>> proposeImportSources(
            @RequestParam Long universeId,
            @RequestBody Map<String, Object> data) {
        scopeGuard.requireUniverse(universeId);
        return ResponseEntity.ok(SuccessResponse.success(payloadSourceResolver.propose(universeId, data)));
    }

    @PostMapping("/import-branch")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> importAsBranch(
            @RequestParam Long universeId,
            @RequestParam(defaultValue = "ALL") ExportScope scope,
            @RequestBody Map<String, Object> data) {
        scopeGuard.requireUniverse(universeId);
        String userId = AuthContext.getCurrentUserId();
        return ResponseEntity.ok(SuccessResponse.success(
                exportImportService.importAsNewBranch(universeId, userId, data, scope)));
    }

}
