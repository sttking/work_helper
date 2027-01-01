package com.daquv.quvi.service.sql;

import com.daquv.quvi.exception.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * v3.0 SQL Proxy 가 돌려주던 <b>레거시 스키마 응답 envelope</b> {@code {success, message, data:[{...}]}}
 * (row-object 리스트)을 {@code List<Map>} 로 변환하는 격리 어댑터.
 *
 * <p>신규 canonical 응답은 header+row-array 캐리어이며 {@link ProxyService#fetchSchema} 가 우선
 * 처리한다. 이 어댑터는 캐리어가 아닌(= {@code columns} 헤더가 없는) 응답에 대한 <b>한시적 fallback</b>
 * 이다 — 이미 v3.0 포맷으로 배포된 고객사 gateway 를 위해서만 존재한다.
 *
 * <p><b>레거시 지원 종료(sunset) 시 이 클래스와 {@code ProxyService.fetchSchema} 의 fallback 호출
 * 한 줄만 지우면 제거가 끝난다</b> — "tolerant reader 금지"의 범위한정 예외다.
 */
@Component
public class LegacySchemaResponseAdapter {

    /**
     * 행 키를 소문자로 정규화한다 — 외부 backend 가 키 case 를 다르게 돌려줘도
     * {@link com.daquv.quvi.service.introspection.IntrospectionStrategy} 가 소문자 필드명으로
     * 일관되게 읽도록(캐리어 경로와 동일 규약).
     *
     * @param queryFailure {@code success=false} 의 {@code message}(null 일 수 있다)를 캐리어 실패와 같은
     *                     질의 실패 예외로 바꾼다
     */
    public List<Map<String, Object>> readRows(JsonNode root, String url,
                                              Function<String, BusinessException> queryFailure) {
        if (!root.path("success").asBoolean(false)) {
            throw queryFailure.apply(root.path("message").asText(null));
        }
        JsonNode data = root.path("data");
        if (!data.isArray()) {
            throw ProxyService.upstreamFault("프록시 introspection 응답에 columns/data 가 없습니다", url, null);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (JsonNode row : data) {
            Map<String, Object> m = new LinkedHashMap<>();
            row.fields().forEachRemaining(e ->
                    m.put(e.getKey().toLowerCase(Locale.ROOT), scalar(e.getValue())));
            rows.add(m);
        }
        return rows;
    }

    /** 메타데이터 응답이라 스칼라만 온다는 전제 — 객체·배열이 섞이면 {@code asText()} 가 빈 문자열로 뭉갠다. */
    private static Object scalar(JsonNode n) {
        if (n == null || n.isNull()) {
            return null;
        }
        if (n.isTextual()) {
            return n.asText();
        }
        if (n.isBoolean()) {
            return n.asBoolean();
        }
        if (n.isInt() || n.isLong()) {
            return n.asLong();
        }
        if (n.isNumber()) {
            return n.numberValue();
        }
        return n.asText();
    }
}
