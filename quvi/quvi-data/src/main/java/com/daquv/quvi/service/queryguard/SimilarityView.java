package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.queryguard.gate.similarity.Neighbor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 유사도 검색 화면 둘(프로브·Bench)이 함께 약속하는 것 — 이웃 수 상한, 이웃 한 줄의 모양, 없는 DB Source 거절.
 * 한쪽에서만 바꾸면 같은 SQL 을 두 화면이 다르게 보인다.
 */
final class SimilarityView {

    /** 기본 이웃 수 — 게이트의 응답 대안 개수(3)보다 넓게 본다(화면은 분포를 봐야 하므로). */
    static final int DEFAULT_K = 10;
    /** 화면 폭주 방지 상한. pool 이 DbSource 단위라 이 이상은 목록으로 볼 일. */
    static final int MAX_K = 50;

    private SimilarityView() {
    }

    static int clampK(Integer k) {
        return Math.min(Math.max(k != null ? k : DEFAULT_K, 1), MAX_K);
    }

    static List<Map<String, Object>> neighbors(List<Neighbor> neighbors) {
        List<Map<String, Object>> rows = new ArrayList<>(neighbors.size());
        for (Neighbor neighbor : neighbors) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("sqlId", neighbor.sqlId());
            row.put("safeSql", neighbor.safeSql());
            row.put("score", neighbor.score());
            rows.add(row);
        }
        return rows;
    }

    static BusinessException dbSourceNotFound(long dbConnectionId) {
        return new BusinessException(ExceptionMessage.NOT_FOUND, "DB Source 없음: " + dbConnectionId);
    }
}
