package com.daquv.quvi.controller;

import java.time.LocalDate;
import java.util.Map;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.trace.AnalysisEvidenceFilter;
import com.daquv.quvi.dto.trace.AnalysisEvidenceFilter.UserMatch;
import com.daquv.quvi.service.nl2sql.AnalysisEvidenceOverviewService;
import com.daquv.quvi.service.nl2sql.AnalysisEvidenceReadService;

import lombok.RequiredArgsConstructor;

/**
 * Semantic Layer 항목 기준의 분석 근거 모아 보기 — <b>읽기뿐이다</b>. 기록은 답변이 남기고 여기서는 고치지도
 * 지우지도 않는다. 범위 판정은 Trace 와 같다 — 남의 발화를 읽는 역할이 자기가 선 Universe 의 것만 본다.
 */
@RestController
@RequestMapping("/analysis-evidence")
@RequiredArgsConstructor
public class AnalysisEvidenceController {

    private static final int MAX_PAGE_SIZE = 200;

    private final AnalysisEvidenceReadService readService;
    private final AnalysisEvidenceOverviewService overviewService;

    /** 항목을 고르지 않은 전체 — 많이 나온 질문·질의 유형·Table selection 비율. {@code userId} 는 정확히 같은 계정 하나다. */
    @GetMapping("/overview")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> overview(
            @RequestParam(required = false) Long universeId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String channel,
            @RequestParam(required = false) String type,
            @RequestParam(defaultValue = "false") boolean excludeStarter) {
        return ResponseEntity.ok(SuccessResponse.success(overviewService.overview(
                AuthContext.getCurrentUserId(), AuthContext.getCurrentRoles(),
                universeId, from, to, userId, channel, type, excludeStarter)));
    }

    /** Semantic Table 하나와, 같은 turn 에 함께 오른 Expression·Join 의 단계별 건수. */
    @GetMapping("/summary")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> summary(
            @RequestParam String table,
            @RequestParam(required = false) Long universeId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String userId,
            @RequestParam(defaultValue = "false") boolean exactUser,
            @RequestParam(required = false) String channel) {
        return ResponseEntity.ok(SuccessResponse.success(readService.summary(
                AuthContext.getCurrentUserId(), AuthContext.getCurrentRoles(),
                table, new AnalysisEvidenceFilter(universeId, from, to, userId, UserMatch.of(exactUser), channel))));
    }

    /** 항목 하나의 기록 — 한 줄은 답변 SQL 하나. {@code kind} 는 M·E·J, {@code key} 는 이름 또는 expr. */
    @GetMapping("/records")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> records(
            @RequestParam String kind,
            @RequestParam String key,
            @RequestParam(required = false) Long universeId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String userId,
            @RequestParam(defaultValue = "false") boolean exactUser,
            @RequestParam(required = false) String channel,
            @RequestParam(required = false) String stage,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return ResponseEntity.ok(SuccessResponse.success(readService.records(
                AuthContext.getCurrentUserId(), AuthContext.getCurrentRoles(),
                kind, key, new AnalysisEvidenceFilter(universeId, from, to, userId, UserMatch.of(exactUser), channel),
                stage, sort,
                Math.max(0, page), Math.max(1, Math.min(size, MAX_PAGE_SIZE)))));
    }
}
