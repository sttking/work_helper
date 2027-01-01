package com.daquv.quvi.controller;

import com.daquv.quvi.dto.audit.AuditActionKindCounts;
import com.daquv.quvi.dto.audit.AuditLogCondition;
import com.daquv.quvi.dto.audit.AuditLogRowDto;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditActionKind;
import com.daquv.quvi.service.audit.AuditLogReadScope;
import com.daquv.quvi.service.audit.AuditOrigin;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Audit Log 읽기 — <b>읽기뿐이다</b>. 고치거나 지우는 자리는 여기에도 다른 어디에도 없다.
 *
 * <p>누가 어느 줄까지 읽는지는 {@link AuditLogReadScope} 가 정한다 — 파일 내려받기도 같은 판정을 쓴다.
 */
@RestController
@RequestMapping("/audit-log")
@RequiredArgsConstructor
public class AuditLogController {

    // 바꾼 갈래의 줄과 막힌 줄만. 없거나 모르는 값이면 전부다 — 이 경로를 함께 읽는 다른 화면(MCP Gateway)이 조회를 본다.
    private static final String VIEW_CHANGES = "changes";

    private static final String PART_ROWS = "rows";

    private static final String PART_COUNTS = "counts";

    private final AuditLogService auditLogService;

    private final AuditLogReadScope readScope;

    /**
     * {@code part} 가 {@code rows} 면 그 page 의 줄만, {@code counts} 면 건수(줄 수·page 수·갈래별·막힌 줄·두 범위)만 준다. 없거나
     * 모르는 값이면 둘 다다. 세기는 조건에 맞는 줄을 끝까지 읽어 page 보다 늦다 — Audit Log 화면은 둘을 따로 불러 줄을 먼저 그린다.
     */
    @GetMapping
    public ResponseEntity<SuccessResponse<Map<String, Object>>> read(
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) String actionKind,
            @RequestParam(required = false) String target,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Boolean allowed,
            @RequestParam(required = false) String actionPrefix,
            @RequestParam(required = false) String channel,
            @RequestParam(required = false) String tokenId,
            @RequestParam(required = false) String requestId,
            @RequestParam(required = false) String view,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            @RequestParam(required = false) String part) {
        AuditActionKind kind = parseActionKind(actionKind);
        boolean changes = VIEW_CHANGES.equals(view);
        AuditLogCondition condition = readScope.narrow(new AuditLogCondition(actor, kind, target, from, to, allowed,
                actionPrefix, parseChannel(channel), changes, null, tokenId, requestId));
        Map<String, Object> body = new LinkedHashMap<>();
        if (PART_ROWS.equals(part)) {
            var rows = auditLogService.rows(condition, sort, page, size);
            putRows(body, rows.rows(), rows.page(), rows.size(), rows.sort());
        } else if (PART_COUNTS.equals(part)) {
            // 줄 수는 갈래별 건수에서 낸다 — 목록과 건수가 한 규칙 표로 거르고 세므로(AU-C5) 다시 세지 않는다.
            AuditActionKindCounts counts = auditLogService.counts(condition);
            putCounts(body, changes ? counts.changesOrBlocked(kind) : counts.total(kind),
                    AuditLogService.safeSize(size), counts, kind);
        } else {
            var result = auditLogService.search(condition, sort, page, size);
            putRows(body, result.rows(), result.page(), result.size(), result.sort());
            putCounts(body, result.total(), result.size(), result.counts(), kind);
        }
        return ResponseEntity.ok(SuccessResponse.success(body));
    }

    private static void putRows(Map<String, Object> body, List<AuditLog> rows, int page, int size, String sort) {
        body.put("rows", rows.stream().map(AuditLogRowDto::of).toList());
        body.put("page", page);
        body.put("size", size);
        body.put("sort", sort);
    }

    private static void putCounts(Map<String, Object> body, long total, int size, AuditActionKindCounts counts,
                                  AuditActionKind kind) {
        Map<String, Long> actionKindCounts = new LinkedHashMap<>();
        for (AuditActionKind each : AuditActionKind.values()) {
            actionKindCounts.put(each.name(), counts.byKind().getOrDefault(each, 0L));
        }
        body.put("totalElements", total);
        body.put("totalPages", (int) ((total + size - 1) / size));
        body.put("actionKindCounts", actionKindCounts);
        body.put("blockedCount", counts.blocked());
        // 두 범위의 줄 수 — 어느 쪽을 보고 있든 화면이 둘 다 보인다. 갈래별 건수와 달리 Action kind 조건은 건다.
        Map<String, Long> viewCounts = new LinkedHashMap<>();
        viewCounts.put(VIEW_CHANGES, counts.changesOrBlocked(kind));
        viewCounts.put("all", counts.total(kind));
        body.put("viewCounts", viewCounts);
    }

    // 모르는 갈래는 걸지 않는다 — 옛 링크가 목록을 비우지 않게.
    private static AuditActionKind parseActionKind(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return AuditActionKind.valueOf(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // 모르는 채널도 걸지 않는다 — 같은 이유.
    private static String parseChannel(String raw) {
        if (raw == null) {
            return null;
        }
        String channel = raw.trim().toLowerCase(Locale.ROOT);
        return AuditOrigin.CHANNELS.contains(channel) ? channel : null;
    }
}
