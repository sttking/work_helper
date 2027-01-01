package com.daquv.quvi.controller;

import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.AddEvalCasesResponse;
import com.daquv.quvi.dto.eval.GlobalEvalSettings;
import com.daquv.quvi.dto.eval.ResetEvalSettingsRequest;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.dto.eval.EvalCaseClassifyRequest;
import com.daquv.quvi.dto.eval.EvalCaseClassifyResponse;
import com.daquv.quvi.dto.eval.EvalCaseListResponse;
import com.daquv.quvi.dto.eval.EvalCaseSearch;
import com.daquv.quvi.dto.eval.EvalCaseSlReferencesRequest;
import com.daquv.quvi.dto.eval.EvalCaseSlReferencesResponse;
import com.daquv.quvi.dto.eval.EvalCaseBulkDeleteRequest;
import com.daquv.quvi.dto.eval.EvalCaseHistoryEntryDto;
import com.daquv.quvi.dto.eval.EvalCaseCurrent;
import com.daquv.quvi.dto.eval.EvalCasePatch;
import com.daquv.quvi.dto.eval.EvalComparisonPatch;
import com.daquv.quvi.dto.eval.EvalComparisonSettings;
import com.daquv.quvi.dto.eval.EvalRunCaseComparisonDto;
import com.daquv.quvi.dto.eval.EvalRunSettingsDiffDto;
import com.daquv.quvi.dto.eval.EvalRunPageDto;
import com.daquv.quvi.dto.eval.EvalRunResultDto;
import com.daquv.quvi.dto.eval.EvalRunResultsPageDto;
import com.daquv.quvi.dto.eval.EvalRunSummaryDto;
import com.daquv.quvi.dto.eval.EvalProfileDto;
import com.daquv.quvi.dto.eval.EvalProfileRequest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.service.eval.EvalCaseClassificationService;
import com.daquv.quvi.service.eval.EvalCaseReferenceService;
import com.daquv.quvi.service.eval.EvalCaseSearchService;
import com.daquv.quvi.service.eval.EvalCrudService;
import com.daquv.quvi.service.eval.GlobalEvalSettingsService;
import com.daquv.quvi.service.eval.EvalProfileService;
import com.daquv.quvi.service.eval.casefile.EvalCaseFileService;
import com.daquv.quvi.service.eval.casefile.EvalCaseSheetFormat.FormOptions;
import com.daquv.quvi.service.eval.EffortPresetVerdictService;
import com.daquv.quvi.service.eval.EvalRunComparisonService;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.service.sl.EvalCaseImpactService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.util.PageBounds;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

import java.util.List;
import java.util.Map;
import java.util.Set;

@Slf4j
@RestController
@RequestMapping("/api/eval")
@RequiredArgsConstructor
public class EvalExecutionController {

    /** Eval Case 내보내기에서 시트가 나를 수 없어 뺀 케이스 수 — web 이 그대로 넘겨 화면이 알린다. */
    public static final String SKIPPED_CASES_HEADER = "X-Skipped-Cases";

    private final GlobalEvalSettingsService globalEvalSettingsService;
    private final EvalCrudService evalCrudService;
    private final EvalRunService evalRunService;
    private final EvalRunComparisonService evalRunComparisonService;
    private final EffortPresetVerdictService effortPresetVerdictService;
    private final EvalCaseClassificationService evalCaseClassificationService;
    private final EvalCaseReferenceService evalCaseReferenceService;
    private final UniverseScopeGuard scopeGuard;
    private final EvalProfileService evalProfileService;
    private final EvalCaseFileService evalCaseFileService;
    private final EvalCaseImpactService evalCaseImpactService;
    private final EvalCaseSearchService evalCaseSearchService;

    // ── SQL Test CRUD ──

    /**
     * Eval Case 는 version 에 산다 — {@code versionId} 를 비우면 그 Universe 의 active main 을 읽는다. 검색·좁히기 낱값
     * ({@link EvalCaseSearch#of})을 주면 거기 드는 Eval Case 만 싣는다.
     */
    @GetMapping("/sql")
    public ResponseEntity<SuccessResponse<List<EvalCaseListResponse>>> getEvalCases(
            @RequestParam Long universeId,
            @RequestParam(required = false) Long versionId,
            @RequestParam MultiValueMap<String, String> params) {
        scopeGuard.requireUniverse(universeId);
        if (versionId != null) {
            scopeGuard.requireVersion(versionId);
        }
        EvalCaseSearch search = EvalCaseSearch.of(params);
        if (search.hasRun()) {
            scopeGuard.requireEvalRun(search.run());
        }
        List<EvalCaseListResponse> response = evalCrudService.getEvalCases(universeId, versionId).stream()
                .map(list -> evalCaseSearchService.search(list, search))
                .toList();
        return ResponseEntity.ok(SuccessResponse.success(response));
    }

    /**
     * 케이스별 최신 결과(agent run 포함). eval 페이지가 실행 없이 결과를 인라인으로
     * 보여주는 데 사용 — 실행은 agent 로 분리, 페이지는 결과 viewer + per-test 편집기.
     *
     * <p>versionId(Branch)에 결과가 없는 케이스는 base(source) version 결과로 채워 보여준다 — ReadEval view status
     * 와 동일한 display 전용 baseline fallback. 페이지가 active branch 에 bind 되면서
     * 갓 fork 한 Branch 에서 빈 표가 되지 않게 하고, 페이지·봇이 같은 결과를 보게 한다.
     */
    @GetMapping("/sql/latest-results")
    public ResponseEntity<SuccessResponse<List<EvalRunResultDto>>> getLatestResults(
            @RequestParam Long universeId,
            @RequestParam(required = false) Long versionId) {
        scopeGuard.requireUniverse(universeId);
        if (versionId != null) {
            scopeGuard.requireVersion(versionId);
        }
        // 진입 경로 — 결과 행은 싣지 않는다(NONE). 결과표는 accordion 펼침 시 /sql/results/{id} 로
        // on-demand 로딩하므로 진입 payload·quvi 힙(gold/pred text_store) 읽기를 없앤다.
        return ResponseEntity.ok(SuccessResponse.success(
                evalRunService.getLatestResultsPerTestWithBaseline(universeId, versionId,
                        EvalRunService.ResultLoad.NONE)));
    }

    /**
     * 단건 결과 상세 — full gold/pred 결과 행 포함. 목록(latest-results)은 잘린 preview 만 싣고,
     * accordion 펼침 시 그 케이스의 전체 표를 이 엔드포인트로 on-demand 로 받는다.
     */
    @GetMapping("/sql/results/{resultId}")
    public ResponseEntity<SuccessResponse<EvalRunResultDto>> getResultDetail(@PathVariable Long resultId) {
        scopeGuard.requireTestResult(resultId);
        return ResponseEntity.ok(SuccessResponse.success(evalRunService.getResultDetail(resultId)));
    }

    @PostMapping("/sql/eval-cases")
    public ResponseEntity<SuccessResponse<AddEvalCasesResponse>> addEvalCases(
            @RequestBody AddEvalCasesRequest request) {
        scopeGuard.requireUniverse(request.getUniverseId());
        if (request.getVersionId() != null) {
            scopeGuard.requireVersion(request.getVersionId());
        }
        AddEvalCasesResponse response = evalCrudService.addEvalCases(request);
        return ResponseEntity.ok(SuccessResponse.success(response));
    }

    /**
     * Eval Case 파일(xlsx/xls/csv/json) 반입. 거절 행의 {@code index} 는 파일의 행 번호다.
     * 결과비교 옵션 폼 값은 해당 셀이 빈 케이스에만 얹히고, 안 보내면 NULL(전역 따름)로 저장된다.
     */
    @PostMapping("/sql/eval-cases/import")
    public ResponseEntity<SuccessResponse<AddEvalCasesResponse>> importEvalCases(
            @RequestParam("file") MultipartFile file,
            @RequestParam Long universeId,
            @RequestParam(required = false) Long versionId,
            @RequestParam(required = false) Boolean ignoreRowOrder,
            @RequestParam(required = false) Boolean ignoreColumnOrder,
            @RequestParam(required = false) Boolean allowExtraColumn,
            @RequestParam(required = false) Double tolerance,
            @RequestParam(required = false) Boolean overwriteExisting) {
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "파일 읽기 실패. 파일을 다시 올려 주세요.");
        }
        return importEvalCaseFile(file.getOriginalFilename(), bytes, universeId, versionId,
                new FormOptions(ignoreRowOrder, ignoreColumnOrder, allowExtraColumn, tolerance), overwriteExisting);
    }

    /** 같은 반입을 파일 바이트로 — 반입 카드가 누른 사람으로 부른다. */
    public ResponseEntity<SuccessResponse<AddEvalCasesResponse>> importEvalCaseFile(String filename, byte[] bytes,
            Long universeId, Long versionId, FormOptions form, Boolean overwriteExisting) {
        requireImportScope(universeId, versionId);
        return ResponseEntity.ok(SuccessResponse.success(evalCaseFileService.importFile(filename, bytes, universeId,
                versionId, form, overwriteExisting)));
    }

    /** 반입이 각 행을 어떻게 할지 — 쓰지 않는다. 반입 카드가 세워지기 전에 부른다. */
    public List<EvalCaseFileService.PlannedRow> planEvalCaseImport(String filename, byte[] bytes, Long universeId,
            Long versionId, FormOptions form) {
        requireImportScope(universeId, versionId);
        return evalCaseFileService.plan(filename, bytes, universeId, versionId, form);
    }

    private void requireImportScope(Long universeId, Long versionId) {
        scopeGuard.requireUniverse(universeId);
        if (versionId != null) {
            scopeGuard.requireVersion(versionId);
        }
    }

    /**
     * Eval Case 파일 반출. {@code evalCaseIds} 를 안 보내면 그 version 의 전부, 보내면 그 id 만이다(빈 값은 0건) —
     * 검색 거르기는 부르는 쪽이 {@code GET /sql} 로 거른 목록을 id 로 풀어 넘기고 여기서 다시 해석하지 않는다.
     */
    @GetMapping("/sql/eval-cases/export")
    public ResponseEntity<byte[]> exportEvalCases(
            @RequestParam Long universeId,
            @RequestParam(required = false) Long versionId,
            @RequestParam(required = false) String evalCaseIds,
            @RequestParam(defaultValue = "xlsx") String format) throws IOException {
        scopeGuard.requireUniverse(universeId);
        if (versionId != null) {
            scopeGuard.requireVersion(versionId);
        }
        return exportedFile(universeId, versionId, EvalCaseFileService.parseEvalCaseIds(evalCaseIds), format);
    }

    /**
     * 같은 반출의 거른 판 — id 목록을 본문에 싣는다. 거른 id 의 수는 데이터에 달려 query string 에 실으면 요청 줄 한도를 넘는다
     * (UX-I23). 본문의 {@code evalCaseIds} 는 GET 과 같은 표기("12-20,30")다.
     */
    @PostMapping("/sql/eval-cases/export")
    public ResponseEntity<byte[]> exportFilteredEvalCases(@RequestBody Map<String, Object> body) throws IOException {
        Long universeId = body.get("universeId") instanceof Number n ? n.longValue() : null;
        if (universeId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "universeId 가 필요합니다.");
        }
        Long versionId = body.get("versionId") instanceof Number n ? n.longValue() : null;
        String format = body.get("format") instanceof String f && !f.isBlank() ? f : "xlsx";
        String evalCaseIds = body.get("evalCaseIds") instanceof String t ? t : "";
        scopeGuard.requireUniverse(universeId);
        if (versionId != null) {
            scopeGuard.requireVersion(versionId);
        }
        return exportedFile(universeId, versionId, EvalCaseFileService.parseEvalCaseIds(evalCaseIds), format);
    }

    private ResponseEntity<byte[]> exportedFile(Long universeId, Long versionId, Set<Integer> evalCaseIds, String format)
            throws IOException {
        EvalCaseFileService.ExportedFile exported = evalCaseFileService.export(universeId, versionId, evalCaseIds, format);
        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        // 시트가 나를 수 없어 뺀 케이스가 있으면 건수를 헤더로 — 받은 파일이 전부인 줄 알면 빠진 케이스를 모른 채 쓴다.
        if (exported.skipped() > 0) response.header(SKIPPED_CASES_HEADER, String.valueOf(exported.skipped()));
        return response
                .contentType(MediaType.parseMediaType(exported.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(exported.filename()).build().toString())
                .body(exported.bytes());
    }

    @PostMapping("/sql/eval-cases/{id}")
    public ResponseEntity<SuccessResponse<Void>> updateEvalCase(
            @PathVariable Integer id, @RequestBody EvalCaseRequest request) {
        scopeGuard.requireEvalCase(id);
        evalCrudService.updateEvalCase(id, request);
        return ResponseEntity.ok(SuccessResponse.success(null));
    }

    /** 케이스 하나의 질문·Gold SQL·결과 비교 설정 — 제안 카드가 [Apply] 직전에 지금 값을 다시 읽는다. */
    @GetMapping("/sql/eval-cases/{id}/partial")
    public ResponseEntity<SuccessResponse<EvalCaseCurrent>> getPartial(@PathVariable Integer id) {
        scopeGuard.requireEvalCase(id);
        return ResponseEntity.ok(SuccessResponse.success(evalCrudService.readCurrent(id)));
    }

    /** 질문·Gold SQL·결과 비교 설정의 부분 변경 — 넘긴 칸만. 사람이 누른 [Apply] 만 이 길로 온다. */
    @PostMapping("/sql/eval-cases/{id}/partial")
    public ResponseEntity<SuccessResponse<EvalCaseCurrent>> updatePartial(
            @PathVariable Integer id, @RequestBody EvalCasePatch patch) {
        scopeGuard.requireEvalCase(id);
        return ResponseEntity.ok(SuccessResponse.success(evalCrudService.updatePartial(id, patch)));
    }

    /** 케이스 하나의 결과 비교 설정 — 제안 카드가 [적용] 직전에 지금 값을 다시 읽는다. */
    @GetMapping("/sql/eval-cases/{id}/comparison")
    public ResponseEntity<SuccessResponse<EvalComparisonSettings>> getComparison(@PathVariable Integer id) {
        scopeGuard.requireEvalCase(id);
        return ResponseEntity.ok(SuccessResponse.success(evalCrudService.readComparison(id)));
    }

    /** 결과 비교 설정의 부분 변경 — 넘긴 칸만. 사람이 누른 [적용] 만 이 길로 온다(agent 는 제안만 한다). */
    @PostMapping("/sql/eval-cases/{id}/comparison")
    public ResponseEntity<SuccessResponse<EvalComparisonSettings>> updateComparison(
            @PathVariable Integer id, @RequestBody EvalComparisonPatch patch) {
        scopeGuard.requireEvalCase(id);
        return ResponseEntity.ok(SuccessResponse.success(evalCrudService.updateComparison(id, patch)));
    }

    /** 이 Eval Case 가 최근 run 들에서 받은 판정, 오래된 것부터. */
    @GetMapping("/sql/eval-cases/{evalCaseId}/history")
    public ResponseEntity<SuccessResponse<List<EvalCaseHistoryEntryDto>>> getCaseHistory(
            @PathVariable Integer evalCaseId,
            @RequestParam(defaultValue = "12") int limit) {
        scopeGuard.requireEvalCase(evalCaseId);
        return ResponseEntity.ok(SuccessResponse.success(evalRunComparisonService.caseHistory(evalCaseId, limit)));
    }

    /**
     * 저작 화면 프리필 — 케이스가 값을 비웠을 때 실제로 적용되는 전역 폴백값. 화면이 상속값을
     * "전역 따름 (값)" 으로 그리려면 이 값이 필요하다(안 그리면 표시와 적용이 갈린다).
     *
     * <p>{@code universeId}·{@code versionId} 는 화면이 보고 있는 Universe 와 version — 목록({@code GET /sql})이 상속값을
     * 그릴 때 쓰는 기준과 맞춘다. 안 실리면 호출자의 활성 Universe·그 active main 으로 떨어진다.
     */
    @GetMapping("/sql/eval-settings")
    public ResponseEntity<SuccessResponse<GlobalEvalSettings>> getGlobalEvalSettings(
            @RequestParam(required = false) Long universeId,
            @RequestParam(required = false) Long versionId) {
        if (universeId != null) {
            scopeGuard.requireUniverse(universeId);
        }
        if (versionId != null) {
            scopeGuard.requireVersion(versionId);
        }
        return ResponseEntity.ok(SuccessResponse.success(
                globalEvalSettingsService.globalEvalSettings(AuthContext.getCurrentUserId(), universeId, versionId)));
    }

    // ── Eval Profile ──

    @GetMapping("/profiles")
    public ResponseEntity<SuccessResponse<List<EvalProfileDto>>> listEvalProfiles(@RequestParam Long universeId) {
        scopeGuard.requireUniverse(universeId);
        return ResponseEntity.ok(SuccessResponse.success(evalProfileService.list(universeId)));
    }

    @PostMapping("/profiles")
    public ResponseEntity<SuccessResponse<EvalProfileDto>> saveEvalProfile(@RequestBody EvalProfileRequest request) {
        scopeGuard.requireUniverse(request.universeId());
        requireProfileAuthor();
        return ResponseEntity.ok(SuccessResponse.success(
                evalProfileService.save(request.universeId(), request.name(), request.attributes())));
    }

    @PostMapping("/profiles/{name}/delete")
    public ResponseEntity<SuccessResponse<Void>> deleteEvalProfile(
            @PathVariable String name, @RequestParam Long universeId) {
        scopeGuard.requireUniverse(universeId);
        requireProfileAuthor();
        evalProfileService.delete(universeId, name);
        return ResponseEntity.ok(SuccessResponse.success(null));
    }

    // Profile 의 값은 실행한 사람의 Request Attribute 를 대신한다 — 아무 값이나 적는 것은 남의 부서를 자칭하는 일이라,
    // Access Rule 을 고치지 못하는 Universe Admin 이 그것으로 시야를 넓히지 못하게 System Admin 에게만 연다.
    // 고른 Profile 을 Eval Case 에 거는 것은 Eval Case 편집이라 그 문을 그대로 쓴다.
    private static void requireProfileAuthor() {
        if (!AuthContext.hasRole(QuviRole.SYSTEM_ADMIN)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "Eval Profile 을 등록·수정·삭제하는 것은 System Admin 만 할 수 있습니다.");
        }
    }

    /**
     * 채점 설정 초기화 — 지정 케이스(비면 그 Branch 전체)의 결과비교 6항목 + 성능 임계값 3항목을
     * NULL(전역 따름)로 되돌린다. conditionCols·toolLimits 는 건드리지 않는다.
     */
    @PostMapping("/sql/eval-cases/reset-eval-settings")
    public ResponseEntity<SuccessResponse<Map<String, Integer>>> resetEvalSettings(
            @RequestBody ResetEvalSettingsRequest request) {
        scopeGuard.requireUniverse(request.getUniverseId());
        if (request.getVersionId() != null) {
            scopeGuard.requireVersion(request.getVersionId());
        }
        if (request.getEvalCaseIds() != null) {
            // 한 건이라도 범위 밖이면 통째로 거절 — bulk/delete 와 같은 규칙.
            request.getEvalCaseIds().forEach(scopeGuard::requireEvalCase);
        }
        int reset = evalCrudService.resetEvalSettings(request.getUniverseId(), request.getVersionId(),
                request.getEvalCaseIds());
        return ResponseEntity.ok(SuccessResponse.success(Map.of("reset", reset)));
    }

    @PostMapping("/sql/eval-cases/bulk/delete")
    public ResponseEntity<SuccessResponse<Void>> deleteEvalCases(
            @RequestBody EvalCaseBulkDeleteRequest request) {
        if (request.getIds() == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "ids 가 필요합니다.");
        }
        // 한 건이라도 범위 밖이면 통째로 거절한다 — 부분 삭제는 무엇이 지워졌는지 호출자가 알 길이 없다.
        request.getIds().forEach(scopeGuard::requireEvalCase);
        evalCrudService.deleteEvalCases(request.getIds());
        return ResponseEntity.ok(SuccessResponse.success(null));
    }

    // ── Classification ──

    @PostMapping("/sql/classify")
    public ResponseEntity<SuccessResponse<EvalCaseClassifyResponse>> classifyEvalCases(
            @RequestBody EvalCaseClassifyRequest request) {
        scopeGuard.requireUniverse(request.getUniverseId());
        scopeGuard.requireVersion(request.getVersionId());
        EvalCaseClassifyResponse response = evalCaseClassificationService.classify(
                request.getUniverseId(), request.getVersionId(), request.getAxis());
        return ResponseEntity.ok(SuccessResponse.success(response));
    }

    // ── SL References (gold SQL → semantic tables / columns / expressions) ──
    //   per-test references on-demand, 영속 cache 없음.
    //   호출자(UI)는 페이지 lifetime 동안만 JS state 로 들고 있고, version/SL 편집 시
    //   invalidate 한다. POST 인 이유는 evalCaseIds 가 많을 때 URL 길이를 피하기 위함.

    @PostMapping("/sql/sl-references")
    public ResponseEntity<SuccessResponse<EvalCaseSlReferencesResponse>> getEvalCaseSlReferences(
            @RequestBody EvalCaseSlReferencesRequest request) {
        scopeGuard.requireVersion(request.getVersionId());
        if (request.getEvalCaseIds() != null) {
            request.getEvalCaseIds().forEach(scopeGuard::requireEvalCase);
        }
        EvalCaseSlReferencesResponse response = evalCaseReferenceService.extractReferences(
                request.getVersionId(), request.getEvalCaseIds(), request.getPredSqls());
        if (request.getDraftSqls() != null) {
            response.setDrafts(evalCaseReferenceService.analyzeDrafts(request.getVersionId(), request.getDraftSqls()));
        }
        return ResponseEntity.ok(SuccessResponse.success(response));
    }

    // ── Eval Cases 탐색기의 좁히기 ("이 Branch 가 바꾼"·Semantic Column) ──
    //   어느 Eval Case 가 드는지는 agent 가 편집 뒤에 받는 영향 Eval Case 와 같은 판정으로 푼다.

    @GetMapping("/sql/reach/branch-change")
    public ResponseEntity<SuccessResponse<EvalCaseImpactService.Reach>> reachOfBranchChange(
            @RequestParam Long versionId) {
        scopeGuard.requireVersion(versionId);
        return ResponseEntity.ok(SuccessResponse.success(evalCaseImpactService.reachOfBranchChange(versionId)));
    }

    @GetMapping("/sql/reach/column")
    public ResponseEntity<SuccessResponse<EvalCaseImpactService.Reach>> reachOfColumn(
            @RequestParam Long versionId, @RequestParam String table, @RequestParam String column) {
        scopeGuard.requireVersion(versionId);
        return ResponseEntity.ok(SuccessResponse.success(
                evalCaseImpactService.reachOfColumn(versionId, table, column)));
    }

    // ── Run history ──

    @GetMapping("/runs")
    public ResponseEntity<SuccessResponse<List<EvalRunSummaryDto>>> listRuns(
            @RequestParam(required = false) Long universeId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        // "안 주면 전부" 였던 자리 — 비운 요청이 모든 Universe 의 실행 이력을 훑지 않도록 자기 Universe 로 좁힌다.
        Long scoped = universeId == null ? scopeGuard.requireCallerUniverseId() : universeId;
        scopeGuard.requireUniverse(scoped);
        Pageable pageable = PageBounds.of(Math.max(page, 0), Math.min(Math.max(size, 1), 200));
        List<EvalRunSummaryDto> dtos = evalRunService.listRunSummaries(scoped, pageable);
        return ResponseEntity.ok(SuccessResponse.success(dtos));
    }

    /** Universe 의 마지막 완료 run(어느 Branch 든) — 없으면 data 가 비어 있다. */
    @GetMapping("/runs/last-completed")
    public ResponseEntity<SuccessResponse<EvalRunSummaryDto>> getLastCompletedRun(
            @RequestParam(required = false) Long universeId) {
        Long scoped = universeId == null ? scopeGuard.requireCallerUniverseId() : universeId;
        scopeGuard.requireUniverse(scoped);
        return ResponseEntity.ok(SuccessResponse.success(
                evalRunService.lastCompletedRunSummary(scoped).orElse(null)));
    }

    /** run 목록 page — 행마다 실행 조건과 직전 완료 run 대비 나빠진·나아진 case 수가 붙는다. */
    @GetMapping("/runs/page")
    public ResponseEntity<SuccessResponse<EvalRunPageDto>> getRunPage(
            @RequestParam(required = false) Long universeId,
            @RequestParam(required = false) Long versionId,
            @RequestParam(required = false) String triggeredBy,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        Long scoped = universeId == null ? scopeGuard.requireCallerUniverseId() : universeId;
        scopeGuard.requireUniverse(scoped);
        if (versionId != null) {
            scopeGuard.requireVersion(versionId);
        }
        return ResponseEntity.ok(SuccessResponse.success(
                evalRunComparisonService.runPage(scoped, versionId, triggeredBy, sort, page, size)));
    }

    /**
     * 두 run 사이에 바뀐 설정. 기준의 고르는 순서는 {@code /cases} 와 같다. 설정이 남지 않은 run 이 끼면 비교하지 않고 그렇다고 답한다.
     */
    @GetMapping("/runs/{runId}/settings-diff")
    public ResponseEntity<SuccessResponse<EvalRunSettingsDiffDto>> getRunSettingsDiff(
            @PathVariable Long runId,
            @RequestParam(required = false) Long base,
            @RequestParam(required = false) Long baseVersion) {
        scopeGuard.requireEvalRun(runId);
        if (base != null) {
            scopeGuard.requireEvalRun(base);
        }
        if (baseVersion != null) {
            scopeGuard.requireVersion(baseVersion);
        }
        return ResponseEntity.ok(SuccessResponse.success(
                evalRunComparisonService.settingsDiff(runId, base, baseVersion)));
    }

    /**
     * 한 run 의 결과를 기준과 case 마다 짝지은 것. 기준은 {@code base}(run) → {@code baseVersion}(그 version 의 case 별
     * 최신) → 직전 완료 run 순으로 하나다.
     */
    @GetMapping("/runs/{runId}/cases")
    public ResponseEntity<SuccessResponse<EvalRunCaseComparisonDto>> getRunCases(
            @PathVariable Long runId,
            @RequestParam(required = false) Long base,
            @RequestParam(required = false) Long baseVersion,
            @RequestParam(required = false) Long viewVersionId) {
        scopeGuard.requireEvalRun(runId);
        if (base != null) {
            scopeGuard.requireEvalRun(base);
        }
        if (baseVersion != null) {
            scopeGuard.requireVersion(baseVersion);
        }
        if (viewVersionId != null) {
            scopeGuard.requireVersion(viewVersionId);
        }
        return ResponseEntity.ok(SuccessResponse.success(
                evalRunComparisonService.compareCases(runId, base, baseVersion, viewVersionId)));
    }

    /**
     * Run 메타만. 결과 데이터는 GET /runs/{runId}/results 로 페이지네이션해 받는다.
     *
     * <p>⛔ run 과 전체 results 를 한 응답에 담지 말 것 — 클라이언트당 ~10MB 임계에 막힌다.
     */
    @GetMapping("/runs/{runId}/summary")
    public ResponseEntity<SuccessResponse<EvalRunSummaryDto>> getRunSummary(@PathVariable Long runId) {
        scopeGuard.requireEvalRun(runId);
        return ResponseEntity.ok(SuccessResponse.success(evalRunService.getRunSummary(runId)));
    }

    /** 단계마다 그 version 의 가장 최근 완료 run 의 단계 판정 — 기준 run 은 자기 단계의 줄에 선다. */
    @GetMapping("/runs/{runId}/preset-verdict")
    public ResponseEntity<SuccessResponse<EffortPresetVerdictService.Table>> getPresetVerdict(@PathVariable Long runId) {
        scopeGuard.requireEvalRun(runId);
        return ResponseEntity.ok(SuccessResponse.success(effortPresetVerdictService.tableFor(runId)));
    }

    @GetMapping("/runs/{runId}/results")
    public ResponseEntity<SuccessResponse<EvalRunResultsPageDto>> getRunResults(
            @PathVariable Long runId,
            @RequestParam(defaultValue = "0") Long after,
            @RequestParam(defaultValue = "20") int size) {
        scopeGuard.requireEvalRun(runId);
        return ResponseEntity.ok(SuccessResponse.success(evalRunService.getResultsPage(runId, after, size)));
    }

    /**
     * RUNNING 인 run 을 CANCELLED 로 마감한다 — 시작 경로와 무관하게 runId 로 끊는다. 밖의 agent 가 이어 낸 답은
     * 마감된 run 이라 받지 않는다. 이력 화면과 operator tools 의 EditEval op stop 이 함께 부른다.
     *
     * <p>응답의 {@code closed} 는 이 요청이 RUNNING 행을 마감했는가 — 그 사이 다른 쪽이 먼저 마감했으면 false.
     */
    @PostMapping("/runs/{runId}/stop")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> stopRunById(@PathVariable Long runId) {
        scopeGuard.requireEvalRun(runId);
        boolean closed = evalRunService.markCancelledIfRunning(runId);
        return ResponseEntity.ok(SuccessResponse.success(Map.<String, Object>of("runId", runId, "closed", closed)));
    }

    @PostMapping("/runs/{runId}/delete")
    public ResponseEntity<SuccessResponse<Void>> deleteRun(@PathVariable Long runId) {
        scopeGuard.requireEvalRun(runId);
        evalRunService.deleteRun(runId);
        return ResponseEntity.ok(SuccessResponse.success(null));
    }
}
