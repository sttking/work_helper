package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.codemapping.CodeMappingDto;
import com.daquv.quvi.dto.codemapping.CodeMappingSearchResultDto;
import com.daquv.quvi.dto.codemapping.CandidateTableColumnDto;
import com.daquv.quvi.dto.codemapping.CodeValueDto;
import com.daquv.quvi.dto.codemapping.CodeValuePageDto;
import com.daquv.quvi.dto.codemapping.CollectionPreviewDto;
import com.daquv.quvi.dto.codemapping.CollectionResultDto;
import com.daquv.quvi.dto.codemapping.SchedulePreviewDto;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.codemapping.CodeCollectionLog;
import com.daquv.quvi.service.sl.codemapping.CodeMappingCollectionService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingCrudService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingPortabilityService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingService;
import com.daquv.quvi.service.sl.codemapping.CollectionSchedule;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;

/**
 * Code mapping 카탈로그 — 수집·등록·편집·검색 시험.
 *
 * <p>정의와 수기 값은 version 마다 산다: 읽기는 {@code versionId}(없으면 그 Universe 의 active main)를, 쓰기는
 * branch 를 좌표로 받는다. 비워 보낸 쓰기는 active main 으로 풀려 거부된다. mapping id 로 들어오는 요청의
 * version 은 그 행이 말한다. 수집만은 어느 version 에서든 된다 — version 의 행이 아니라 함께 쓰는 수집 값을 쓴다.
 *
 * <p>정의와 수기 값의 쓰기는 operator tools 의 Code Mapping 편집 도구가 같은 service 로 한다 — 판단은 service 에 두고 여기는 좌표와
 * 역할만 잰다. 수집·미리보기·수집 기록·JSON 파일은 operator tools 와 카드가 이 컨트롤러를 그대로 부른다 — 여기의 역할 판정을
 * 옮기면 그쪽도 함께 옮겨진다.
 */
@Slf4j
@RestController
@RequestMapping("/semantic-layer/code-mappings")
@RequiredArgsConstructor
public class CodeMappingController {

    private final CodeMappingCrudService crudService;
    private final CodeMappingCollectionService collectionService;
    private final CodeMappingService searchService;
    private final UniverseScopeGuard scopeGuard;
    private final CodeMappingPortabilityService portabilityService;
    private final ContextVersionResolver contextVersionResolver;

    @GetMapping
    public ResponseEntity<SuccessResponse<List<CodeMappingDto>>> list(
            @RequestParam(required = false) Long universeId,
            @RequestParam(required = false) Long versionId) {
        AuthContext.requireCurationReader();
        Long resolved = readVersion(universeId, versionId);
        return ResponseEntity.ok(SuccessResponse.success(
                crudService.getMappings(AuthContext.getCurrentUserId(), resolved)));
    }

    @PostMapping
    public ResponseEntity<SuccessResponse<CodeMappingDto>> create(@RequestBody CodeMappingDto dto,
            @RequestParam(required = false) Long universeId,
            @RequestParam(required = false) Long versionId) {
        requireEditorDoor();
        requireOwnUniverse(dto.getUniverseId());
        Long target = writeVersion(universeId, versionId);
        return ResponseEntity.ok(SuccessResponse.success(
                crudService.createMapping(AuthContext.getCurrentUserId(), dto, target)));
    }

    @PostMapping("/{mappingId}")
    public ResponseEntity<SuccessResponse<CodeMappingDto>> update(@PathVariable Long mappingId,
            @RequestBody CodeMappingDto dto) {
        requireEditorDoor();
        requireOwnMapping(mappingId);
        return ResponseEntity.ok(SuccessResponse.success(crudService.updateMapping(AuthContext.getCurrentUserId(), mappingId, dto)));
    }

    @PostMapping("/{mappingId}/delete")
    public ResponseEntity<SuccessResponse<Void>> delete(@PathVariable Long mappingId) {
        requireEditorDoor();
        requireOwnMapping(mappingId);
        crudService.deleteMapping(mappingId);
        return ResponseEntity.ok(SuccessResponse.success(null));
    }

    /** 소스에서 코드 값을 긁어 온다 — active main 에서도 된다(수집 값은 version 의 행이 아니다). */
    @PostMapping("/{mappingId}/collect")
    public ResponseEntity<SuccessResponse<CollectionResultDto>> collect(@PathVariable Long mappingId) {
        requireCollector();
        requireOwnMapping(mappingId);
        return ResponseEntity.ok(SuccessResponse.success(collectionService.collect(mappingId)));
    }

    /**
     * 저장 전에 수집 쿼리를 돌려 본다 — 아무것도 쓰지 않는다. {@code versionId} 는 매핑이 편집되는 version 이고, 주면 Universe 는
     * 그 version 의 것이다. 비면 Universe(없으면 요청자의 Universe)의 active main 이다.
     */
    @PostMapping("/collection-preview")
    public ResponseEntity<SuccessResponse<CollectionPreviewDto>> collectionPreview(
            @RequestParam(required = false) Long universeId,
            @RequestParam(required = false) Long versionId,
            @RequestBody CodeMappingDto dto) {
        requireCollector();
        requireOwnUniverse(universeId);
        // 수집이 매핑의 version 으로 소스를 유도한다 — 미리보기만 active main 으로 유도하면 Branch 에서 테이블을 더하거나 옮긴
        // 수집 쿼리가 미리보기와 수집에서 다른 소스로 간다.
        Long resolved = versionId != null ? crudService.universeIdOfVersion(versionId)
                : universeId != null ? universeId
                : crudService.resolveUniverseIdByUser(AuthContext.getCurrentUserId());
        scopeGuard.requireUniverse(resolved);
        return ResponseEntity.ok(SuccessResponse.success(collectionService.preview(resolved, versionId,
                dto.getCollectionQuery(), AuthContext.getCurrentUserId())));
    }

    /**
     * 저장 전에 자동 수집 시점이 실제로 맞는 시각을 본다 — 아무것도 쓰지 않는다. 스케줄러가 읽는 서버의 cron 으로 세야 31일·윤년처럼
     * 건너뛰는 달이 화면과 스케줄러에서 같게 나온다.
     *
     * <p>{@code from} 은 저장된 시점의 다음 회차({@code nextCollectionAt})다 — 주면 그 회차부터 실제로 도는 시각을, 없으면 지금 뒤에
     * cron 이 맞는 시각을 센다. 마지막 수집을 모르는 시각(고치는 중·Branch)을 다음 회차라 부르지 않기 위해서다.
     */
    @GetMapping("/schedule-preview")
    public ResponseEntity<SuccessResponse<SchedulePreviewDto>> schedulePreview(@RequestParam String schedule,
            @RequestParam(required = false) String from) {
        AuthContext.requireCurationReader();
        LocalDateTime now = LocalDateTime.now();
        return ResponseEntity.ok(SuccessResponse.success(SchedulePreviewDto.builder()
                .valid(CollectionSchedule.isValid(schedule))
                .upcoming(from == null || from.isBlank() ? CollectionSchedule.upcoming(schedule, now, 3)
                        : CollectionSchedule.runsFrom(schedule, parseFrom(from), now, 3))
                .build()));
    }

    private static LocalDateTime parseFrom(String from) {
        try {
            return LocalDateTime.parse(from.strip());
        } catch (DateTimeParseException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "from 을 읽을 수 없습니다: " + from);
        }
    }

    /** 그 매핑의 수집 한 벌의 최근 기록 — 최근 것부터. */
    @GetMapping("/{mappingId}/collection-log")
    public ResponseEntity<SuccessResponse<List<CodeCollectionLog.Entry>>> collectionLog(@PathVariable Long mappingId) {
        AuthContext.requireCurationReader();
        requireOwnMapping(mappingId);
        return ResponseEntity.ok(SuccessResponse.success(collectionService.log(mappingId)));
    }

    /** 이 매핑이 질의에 실제로 어떻게 걸리는지 — 등록한 사람이 확인하는 자리. */
    @GetMapping("/{mappingId}/search-test")
    public ResponseEntity<SuccessResponse<List<CodeMappingSearchResultDto>>> searchTest(
            @PathVariable Long mappingId,
            @RequestParam String query,
            @RequestParam(defaultValue = "10") int topN) {
        AuthContext.requireCurationReader();
        requireOwnMapping(mappingId);
        // 매핑 id 로 부른 시험은 그 행의 version 에서 돈다 — 요청의 version 을 쓰면 같은 Column Hint 의 다른 version 값을 시험한다.
        Long resolved = crudService.versionIdOfMapping(mappingId);
        scopeGuard.requireVersion(resolved);
        return ResponseEntity.ok(SuccessResponse.success(collectionService.searchResultsForViewer(mappingId,
                searchService.searchTest(mappingId, query, topN, resolved), AuthContext.getCurrentUserId())));
    }

    // ── JSON export / import ──

    @GetMapping("/export")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> exportJson(
            @RequestParam(required = false) Long universeId,
            @RequestParam(required = false) Long versionId) {
        AuthContext.requireCurationReader();
        return ResponseEntity.ok(SuccessResponse.success(
                portabilityService.export(readVersion(universeId, versionId))));
    }

    /** 계약: {@code deleteMissing} 기본값은 false — JSON 에 없는 매핑을 지우는 것은 호출자가 명시한다. */
    @PostMapping("/import")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> importJson(
            @RequestParam(required = false) Long universeId,
            @RequestParam(required = false) Long versionId,
            @RequestParam(required = false, defaultValue = "false") boolean deleteMissing,
            @RequestBody Map<String, Object> payload) {
        requireEditorDoor();
        Long target = writeVersion(universeId, versionId);
        return ResponseEntity.ok(SuccessResponse.success(
                portabilityService.importJson(target, payload, deleteMissing, AuthContext.getCurrentUserId())));
    }

    /** columnHint 후보 — 사람이 컬럼 이름을 외워 타이핑하지 않게 한다. */
    @GetMapping("/candidate-columns")
    public ResponseEntity<SuccessResponse<List<String>>> candidateColumns(
            @RequestParam(required = false) Long versionId) {
        AuthContext.requireCurationReader();
        Long resolved = versionId != null ? versionId
                : crudService.resolveMainVersionIdByUser(AuthContext.getCurrentUserId());
        scopeGuard.requireVersion(resolved);
        return ResponseEntity.ok(SuccessResponse.success(searchService.listCandidateColumns(resolved)));
    }

    /** 조합 컬럼 입력의 후보 — 조합 컬럼은 {@code 물리테이블.컬럼} 이라 컬럼 이름만으로는 채울 수 없다. */
    @GetMapping("/candidate-table-columns")
    public ResponseEntity<SuccessResponse<List<CandidateTableColumnDto>>> candidateTableColumns(
            @RequestParam(required = false) Long versionId) {
        AuthContext.requireCurationReader();
        Long resolved = versionId != null ? versionId
                : crudService.resolveMainVersionIdByUser(AuthContext.getCurrentUserId());
        scopeGuard.requireVersion(resolved);
        return ResponseEntity.ok(SuccessResponse.success(searchService.listCandidateTableColumns(resolved)));
    }

    // ── 코드 값 ──

    /** {@code withShadowed} 기본값 false — 켜면 직접 입력 값에 가려진 수집 값도 {@code shadowed=true} 로 실린다. */
    @GetMapping("/{mappingId}/values")
    public ResponseEntity<SuccessResponse<List<CodeValueDto>>> values(@PathVariable Long mappingId,
            @RequestParam(required = false, defaultValue = "false") boolean withShadowed,
            @RequestParam(required = false) String query,
            @RequestParam(required = false) String source) {
        AuthContext.requireCurationReader();
        requireOwnMapping(mappingId);
        List<CodeValueDto> values = withShadowed ? crudService.getValuesWithShadowed(mappingId)
                : query == null && source == null ? crudService.getValues(mappingId)
                : crudService.getValues(mappingId, query, source);
        return ResponseEntity.ok(SuccessResponse.success(
                collectionService.valuesForViewer(mappingId, values, AuthContext.getCurrentUserId())));
    }

    /** 값 화면의 한 페이지 — 수집 값이 수십만이면 전부를 한 번에 받는 화면은 그리다 멈춘다. */
    @GetMapping("/{mappingId}/values/page")
    public ResponseEntity<SuccessResponse<CodeValuePageDto>> valuePage(@PathVariable Long mappingId,
            @RequestParam(required = false) String query,
            @RequestParam(required = false) String source,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "100") int size) {
        AuthContext.requireCurationReader();
        requireOwnMapping(mappingId);
        CodeValuePageDto values = crudService.getValuePage(mappingId, query, source, sort, page, size);
        values.setItems(collectionService.valuesForViewer(mappingId, values.getItems(), AuthContext.getCurrentUserId()));
        return ResponseEntity.ok(SuccessResponse.success(values));
    }

    @PostMapping("/{mappingId}/values")
    public ResponseEntity<SuccessResponse<CodeValueDto>> createValue(@PathVariable Long mappingId,
            @RequestBody CodeValueDto dto, @RequestParam(defaultValue = "false") boolean allowDuplicateName) {
        requireEditorDoor();
        requireOwnMapping(mappingId);
        return ResponseEntity.ok(SuccessResponse.success(
                crudService.bulkCreateValues(mappingId, List.of(dto), allowDuplicateName).get(0)));
    }

    @PostMapping("/{mappingId}/values/bulk")
    public ResponseEntity<SuccessResponse<List<CodeValueDto>>> bulkCreateValues(
            @PathVariable Long mappingId, @RequestBody List<CodeValueDto> dtos,
            @RequestParam(defaultValue = "false") boolean allowDuplicateName) {
        requireEditorDoor();
        requireOwnMapping(mappingId);
        return ResponseEntity.ok(SuccessResponse.success(
                crudService.bulkCreateValues(mappingId, dtos, allowDuplicateName)));
    }

    @PostMapping("/values/{valueId}")
    public ResponseEntity<SuccessResponse<CodeValueDto>> updateValue(@PathVariable Long valueId,
            @RequestBody CodeValueDto dto, @RequestParam(defaultValue = "false") boolean allowDuplicateName) {
        requireEditorDoor();
        requireOwnValue(valueId);
        return ResponseEntity.ok(SuccessResponse.success(crudService.updateValue(valueId, dto, allowDuplicateName)));
    }

    @PostMapping("/values/{valueId}/delete")
    public ResponseEntity<SuccessResponse<Void>> deleteValue(@PathVariable Long valueId) {
        requireEditorDoor();
        requireOwnValue(valueId);
        crudService.deleteValue(valueId);
        return ResponseEntity.ok(SuccessResponse.success(null));
    }

    @PostMapping("/{mappingId}/values/bulk/delete")
    public ResponseEntity<SuccessResponse<Void>> bulkDeleteValues(@PathVariable Long mappingId,
            @RequestBody List<Long> valueIds) {
        requireEditorDoor();
        requireOwnMapping(mappingId);
        crudService.bulkDeleteValues(mappingId, valueIds);
        return ResponseEntity.ok(SuccessResponse.success(null));
    }

    /** 읽을 version — 명시가 없으면 그 Universe(없으면 요청자의 Universe)의 active main. */
    private Long readVersion(Long universeId, Long versionId) {
        requireOwnUniverse(universeId);
        Long resolved = versionId != null ? versionId
                : crudService.resolveMainVersionId(universeId != null ? universeId
                        : crudService.resolveUniverseIdByUser(AuthContext.getCurrentUserId()));
        scopeGuard.requireVersion(resolved);
        return resolved;
    }

    /**
     * 쓸 version — 다른 version-bound 쓰기와 같은 해석이다: 비면 active main 으로 풀리고, service 의 쓰기 게이트가
     * 그것을 거부한다. 여기서 branch 를 대신 골라 주지 않는다.
     */
    private Long writeVersion(Long universeId, Long versionId) {
        requireOwnUniverse(universeId);
        Long resolved = versionId != null ? versionId
                : universeId != null ? crudService.resolveMainVersionId(universeId)
                : contextVersionResolver.resolve(null);
        scopeGuard.requireVersion(resolved);
        return resolved;
    }

    /**
     * 요청이 실어 온 좌표를 그대로 믿지 않는다 — 화면이 안 내주는 것과 서버가 막는 것은 다르다.
     *
     * <p>{@code universeId} 가 비면 게이트할 대상이 없다 — 호출자의 설정된 Universe 로 해소하는 것은
     * 이 controller 의 몫이고({@code resolveUniverseIdByUser}), 그 결과는 정의상 자기 Universe 다.
     */
    // 정의·수기 값은 Semantic Layer 라 Semantic Layer 화면과 같은 사람이 들어온다. 쓰기는 service 의 쓰기 게이트가
    // Editor 를 다시 잰다(VersionWriteGuard) — 여기서 운영자를 요구하면 Editor 가 자기 Branch 를 못 고친다.
    // 읽기는 Auditor 까지 여는 curation reader 이고(AuthContext#requireCurationReader), 이 문은 쓰기의 문이다.
    private static void requireEditorDoor() {
        if (!AuthContext.hasUniverseAdminAccess()) {
            AuthContext.requireAnyRole(QuviRole.SL_EDITOR);
        }
    }

    // 사람이 누르는 수집은 PR 을 거치지 않고 active main 이 읽는 수집 값을 바로 바꾸고, 미리보기는 검토 전의 문장을
    // Operator 권한으로 고객 DB 에 돌린다 — 혼자 main 을 바꿀 수 있는 역할(Maintainer)만 연다.
    private static void requireCollector() {
        AuthContext.requireAnyRole(QuviRole.SL_MAINTAINER);
    }

    private void requireOwnUniverse(Long universeId) {
        if (universeId != null) {
            scopeGuard.requireUniverse(universeId);
        }
    }

    /** 매핑은 자기 version 에 산다 — 그 version 으로 소유를 판정한다. */
    private void requireOwnMapping(Long mappingId) {
        scopeGuard.requireVersion(crudService.versionIdOfMapping(mappingId));
    }

    /** 코드 값은 자기 매핑에 매달려 있다 — 매핑의 소유가 곧 값의 소유다. */
    private void requireOwnValue(Long valueId) {
        requireOwnMapping(crudService.mappingIdOfValue(valueId));
    }
}
