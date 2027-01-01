package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.entity.AnomalyRuleType;
import com.daquv.quvi.entity.DetectionStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.anomaly.AnomalyFloor;
import com.daquv.quvi.service.anomaly.AnomalyRules;
import com.daquv.quvi.service.anomaly.DetectionService;
import com.daquv.quvi.service.prospector.DetectionCoverageService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Map;

/**
 * 비정상 조회 모니터링 — 운영자 console 의 창구. 읽기는 Universe Admin 이상과 Auditor, 쓰기(확인·오탐 처리·규칙 저장)는 Universe
 * Admin 이상. 전부 그 사람이 선 Universe 의 것만.
 */
@RestController
@RequestMapping("/detections")
@RequiredArgsConstructor
public class DetectionController {

    private final DetectionService service;

    @GetMapping
    public ResponseEntity<SuccessResponse<DetectionService.Dashboard>> dashboard(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String user,
            @RequestParam(required = false) String type) {
        return ok(service.dashboard(reader(), from, to, user, parseType(type)));
    }

    @GetMapping("/open-count")
    public ResponseEntity<SuccessResponse<DetectionService.OpenCount>> openCount() {
        return ok(service.openCount(reader()));
    }

    @PostMapping("/{id}/status")
    public ResponseEntity<SuccessResponse<DetectionService.DetectionRow>> review(
            @PathVariable("id") Long id, @RequestBody Map<String, String> body) {
        DetectionStatus status;
        try {
            status = DetectionStatus.valueOf(body.get("status"));
        } catch (RuntimeException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "status 는 OPEN, CONFIRMED, FALSE_POSITIVE 중 하나여야 합니다.");
        }
        return ok(service.review(writer(), id, status));
    }

    @PostMapping("/rules")
    public ResponseEntity<SuccessResponse<AnomalyRules>> saveRules(@RequestBody AnomalyRules rules) {
        return ok(service.saveRules(writer(), rules));
    }

    /** 최근 하루 Detection 읽기가 사람 turn 을 얼마나 읽었는가. */
    @GetMapping("/coverage")
    public ResponseEntity<SuccessResponse<DetectionCoverageService.Coverage>> coverage() {
        return ok(service.coverage(reader()));
    }

    @GetMapping("/floor")
    public ResponseEntity<SuccessResponse<AnomalyFloor>> floor() {
        reader();
        return ok(service.floor());
    }

    /** 배포 하한은 System Admin 만 쓴다 — Universe Admin 은 그 아래에서 자기 Universe 의 규칙만 고친다. */
    @PostMapping("/floor")
    public ResponseEntity<SuccessResponse<AnomalyFloor>> saveFloor(@RequestBody AnomalyFloor floor) {
        AuthContext.requireAnyRole(QuviRole.SYSTEM_ADMIN);
        return ok(service.saveFloor(AuthContext.getCurrentUserId(), floor));
    }

    private static String reader() {
        if (!AuthContext.hasUniverseAdminAccess()) {
            AuthContext.requireAnyRole(QuviRole.AUDITOR);
        }
        return AuthContext.getCurrentUserId();
    }

    private static String writer() {
        AuthContext.requireUniverseAdminAccess();
        return AuthContext.getCurrentUserId();
    }

    // 모르는 갈래는 걸지 않는다 — 옛 링크가 목록을 비우지 않게.
    private static AnomalyRuleType parseType(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return AnomalyRuleType.valueOf(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static <T> ResponseEntity<SuccessResponse<T>> ok(T body) {
        return ResponseEntity.ok(SuccessResponse.success(body));
    }
}
