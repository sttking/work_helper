package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.columnlabel.ColumnLabelCreateRequest;
import com.daquv.quvi.dto.columnlabel.ColumnLabelDto;
import com.daquv.quvi.dto.columnlabel.ColumnLabelGroupDto;
import com.daquv.quvi.dto.columnlabel.ColumnLabelSummaryDto;
import com.daquv.quvi.dto.columnlabel.ColumnLabelHistoryDto;
import com.daquv.quvi.dto.columnlabel.ColumnLabelUpdateRequest;
import com.daquv.quvi.dto.common.PageResponseDto;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.entity.ColumnLabel;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.sl.columnlabel.ColumnLabelHistoryService;
import com.daquv.quvi.service.sl.columnlabel.ColumnLabelManagementService;
import com.daquv.quvi.service.sl.columnlabel.ColumnLabelService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Column label 교정·감사 표면.
 *
 * <p>라벨은 생성 즉시 ACTIVE 이므로 사람이 하는 일은 <b>내리는 것</b>이다 — 잘못된
 * 라벨의 거절·편집·비활성. 그래서 이 표면은 agent 에게 열리지 않는다: 자동 적립의 감사를
 * 자동에게 주면 감사가 사라진다.
 *
 * <p>{@code PENDING} 은 사람 할 일 큐가 아니라 <b>얼리지 못한 것들</b>이다 — 사람이 내린 컬럼,
 * 캐시 키가 의미를 미결정하는 alias, 절 분해가 없어 가드가 판정 못 한 것.
 */
@Slf4j
@RestController
@RequestMapping("/semantic-layer/column-labels")
@RequiredArgsConstructor
public class ColumnLabelController {

    private final ColumnLabelManagementService managementService;
    private final ColumnLabelService columnLabelService;
    private final UniverseScopeGuard scopeGuard;

    /**
     * 상태로 거른 목록. 상태는 한 목록을 나눈 필터지 서로 다른 목록이 아니다 —
     * {@code AUTO_GATE} 는 {@code ACTIVE} 중 기계가 얼린 것만 보는 렌즈다.
     */
    @GetMapping
    public ResponseEntity<SuccessResponse<List<ColumnLabelDto>>> list(
            @RequestParam(defaultValue = "PENDING") String status) {
        AuthContext.requireCurationReader();
        if (ColumnLabelManagementService.AUTO_GATE_LENS.equalsIgnoreCase(status)) {
            return ResponseEntity.ok(SuccessResponse.success(
                    managementService.getColumnLabelsByStatus("ACTIVE").stream()
                            .filter(c -> ColumnLabel.AUTO_GATE_REVIEWER.equals(c.getReviewedBy()))
                            .toList()));
        }
        return ResponseEntity.ok(SuccessResponse.success(
                managementService.getColumnLabelsByStatus(status)));
    }

    /**
     * 운영 화면의 한 페이지 — 상태 하나에 라벨이 수천이면 전부를 한 번에 받는 화면은 그리다 멈춘다. {@code status} 는 쉼표로
     * 여럿을 잇고, 비우면 전부다.
     */
    @GetMapping("/page")
    public ResponseEntity<SuccessResponse<PageResponseDto<ColumnLabelDto>>> page(
            @RequestParam(defaultValue = "PENDING") String status,
            @RequestParam(required = false) String query,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        AuthContext.requireCurationReader();
        return ResponseEntity.ok(SuccessResponse.success(
                managementService.getColumnLabelPage(status, query, sort, page, size)));
    }

    /** 상태별 행 수 — 목록과 같은 검색어를 건다. */
    @GetMapping("/summary")
    public ResponseEntity<SuccessResponse<ColumnLabelSummaryDto>> summary(
            @RequestParam(required = false) String query) {
        AuthContext.requireCurationReader();
        return ResponseEntity.ok(SuccessResponse.success(managementService.getSummary(query)));
    }

    /** 이 Universe 의 LABEL Node 가 켜져 있는가 — 꺼져 있으면 목록이 비어 있는 까닭이 그것이다. */
    @GetMapping("/node")
    public ResponseEntity<SuccessResponse<Map<String, Boolean>>> node() {
        AuthContext.requireCurationReader();
        return ResponseEntity.ok(SuccessResponse.success(Map.of("labelNodeOn", managementService.isLabelNodeOn())));
    }

    /** 같은 라벨 문구로 묶은 한 쪽. {@code sort} 는 {@code label|columns,asc|desc} — 묶음의 순서이고 묶음 안의 행은 늘 같이 간다. */
    @GetMapping("/label-groups")
    public ResponseEntity<SuccessResponse<PageResponseDto<ColumnLabelGroupDto>>> labelGroups(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String query,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        AuthContext.requireCurationReader();
        return ResponseEntity.ok(SuccessResponse.success(
                managementService.getLabelGroupPage(status, query, sort, page, size)));
    }

    /** 바뀐 기록, 최근 것부터. Universe 는 요청이 아니라 호출자 신원이 정한다. */
    @GetMapping("/history")
    public ResponseEntity<SuccessResponse<List<ColumnLabelHistoryDto>>> history(
            @RequestParam(required = false) String columnName,
            @RequestParam(defaultValue = "" + ColumnLabelHistoryService.DEFAULT_LIMIT) int limit) {
        AuthContext.requireCurationReader();
        return ResponseEntity.ok(SuccessResponse.success(managementService.getHistory(columnName, limit)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<SuccessResponse<ColumnLabelDto>> get(@PathVariable Long id) {
        AuthContext.requireCurationReader();
        requireOwnLabel(id);
        return ResponseEntity.ok(SuccessResponse.success(managementService.getColumnLabel(id)));
    }

    @PostMapping
    public ResponseEntity<SuccessResponse<ColumnLabelDto>> create(
            @RequestBody ColumnLabelCreateRequest request) {
        AuthContext.requireCurator();
        return ResponseEntity.ok(SuccessResponse.success(managementService.createColumnLabel(request)));
    }

    @PostMapping("/{id}")
    public ResponseEntity<SuccessResponse<ColumnLabelDto>> update(@PathVariable Long id,
            @RequestBody ColumnLabelUpdateRequest request) {
        AuthContext.requireCurator();
        requireOwnLabel(id);
        return ResponseEntity.ok(SuccessResponse.success(managementService.updateColumnLabel(id, request)));
    }

    @PostMapping("/{id}/delete")
    public ResponseEntity<SuccessResponse<Void>> delete(@PathVariable Long id) {
        AuthContext.requireCurator();
        requireOwnLabel(id);
        managementService.deleteColumnLabel(id);
        return ResponseEntity.ok(SuccessResponse.success(null));
    }

    /** 강제 승격. 반환값은 실제로 바뀐 건수다. */
    @PostMapping("/approve")
    public ResponseEntity<SuccessResponse<Integer>> approve(@RequestBody List<Long> ids) {
        AuthContext.requireCurator();
        return ResponseEntity.ok(SuccessResponse.success(managementService.bulkApprove(ids)));
    }

    @PostMapping("/reject")
    public ResponseEntity<SuccessResponse<Integer>> reject(@RequestBody List<Long> ids) {
        AuthContext.requireCurator();
        return ResponseEntity.ok(SuccessResponse.success(managementService.bulkReject(ids)));
    }

    @PostMapping("/deactivate")
    public ResponseEntity<SuccessResponse<Integer>> deactivate(@RequestBody List<Long> ids) {
        AuthContext.requireCurator();
        return ResponseEntity.ok(SuccessResponse.success(managementService.bulkDeactivate(ids)));
    }

    /**
     * 요청이 실어 온 id 를 그대로 믿지 않는다 — 라벨은 Universe 가 감싼 고객 데이터라, 게이트가 빠지면
     * 남의 Universe 의 라벨을 읽고 고칠 수 있다.
     *
     * <p>일괄 경로(승인·거절·비활성)는 여기 없다 — 그쪽은 서비스가 목록을 자기 Universe 로 이미 좁혀
     * 잡는다. 좌표 하나를 요청이 지목하는 자리에만 이 게이트가 선다.
     */
    private void requireOwnLabel(Long id) {
        scopeGuard.requireUniverse(managementService.getColumnLabel(id).getUniverseId());
    }
}
