package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** render-preview 클라이언트 페이로드({@code rawDataJson})를 읽는다 — 신 포맷과 배포 skew 때의 구 포맷을 모두 받는다. */
@Slf4j
final class RenderPreviewRows {

    private RenderPreviewRows() {
    }

    /**
     * 신 포맷({@code {columns,rows}})을 우선하고, 구 포맷(row-object 배열 {@code [{...}]})은 첫 행 keySet 으로
     * 헤더를 유도한다(wire/version 경계이지 라이브 경로 아님). 실패/빈 입력이면 빈 캐리어.
     */
    static SqlResult parse(String rawDataJson, ObjectMapper objectMapper) {
        if (rawDataJson == null || rawDataJson.isBlank()) return SqlResult.empty(List.of());
        try {
            JsonNode root = objectMapper.readTree(rawDataJson);
            if (root == null || root.isNull()) {
                return SqlResult.empty(List.of());
            }
            if (root.isObject()) {
                // 신 포맷 캐리어 {columns:[{name,type,...}], rows:[[...]]}.
                List<ColumnHeader> cols = ReportDataStorageService.headersFromNode(root.get("columns"));
                List<Object[]> rows = new ArrayList<>();
                JsonNode rowsNode = root.get("rows");
                if (rowsNode != null && rowsNode.isArray()) {
                    for (JsonNode r : rowsNode) {
                        rows.add(objectMapper.convertValue(r, Object[].class));
                    }
                }
                return new SqlResult(cols, rows);
            }
            if (root.isArray()) {
                // 구 포맷 row-object 배열 — 첫 행 keySet 으로 헤더 유도.
                List<Map<String, Object>> legacy = objectMapper.convertValue(
                        root, new TypeReference<List<Map<String, Object>>>() {});
                return legacyRowsToCarrier(legacy);
            }
            return SqlResult.empty(List.of());
        } catch (Exception e) {
            log.warn("rawDataJson 파싱 실패: {}", e.toString());
            return SqlResult.empty(List.of());
        }
    }

    /** 구 포맷 row-object 목록 → 캐리어(첫 행 keySet 을 헤더로, 타입은 OTHER). wire/version 경계 tolerant. */
    private static SqlResult legacyRowsToCarrier(List<Map<String, Object>> legacy) {
        if (legacy == null || legacy.isEmpty()) {
            return SqlResult.empty(List.of());
        }
        Map<String, Object> first = legacy.stream().filter(Objects::nonNull).findFirst().orElse(null);
        if (first == null) {
            return SqlResult.empty(List.of());
        }
        List<String> order = new ArrayList<>(first.keySet());
        List<ColumnHeader> header = new ArrayList<>(order.size());
        for (String name : order) {
            header.add(new ColumnHeader(name, ColumnType.OTHER));
        }
        List<Object[]> rows = new ArrayList<>(legacy.size());
        for (Map<String, Object> m : legacy) {
            if (m == null) {
                rows.add(new Object[order.size()]);
                continue;
            }
            Object[] arr = new Object[order.size()];
            for (int i = 0; i < order.size(); i++) {
                arr[i] = m.get(order.get(i));
            }
            rows.add(arr);
        }
        return new SqlResult(header, rows);
    }
}
