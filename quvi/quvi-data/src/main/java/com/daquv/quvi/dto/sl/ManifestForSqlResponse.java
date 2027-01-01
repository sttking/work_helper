package com.daquv.quvi.dto.sl;

import java.util.List;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * {@code POST /semantic-layer/manifest-for-sql} 응답.
 *
 * <p>{@code manifest} 는 scope 와 무관하게 항상 {@link com.daquv.quvi.service.sl.SlVersionSerializer}
 * 출력과 동일한 shape ({@code semantic_tables / expressions / join_graph / saved_queries}) — 폭만
 * scope 에 따라 다르다. {@code catalogSummary} 는 {@link SemanticScope#RELATED} 일 때만 채워진다.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ManifestForSqlResponse {

    /** 적용된 범위 ({@link SemanticScope#name()}). */
    private String scope;

    /** 서버가 해소한 main semantic layer version id (참고용). */
    private Long versionId;

    /** SQL 을 파싱했는지. false 면 참조 추출 실패 — manifest 는 비고 catalogSummary 만 의미. */
    private boolean parsed;

    /** SQL 참조 table 이 매핑된 semantic table 이름 (정렬). */
    private List<String> matchedTables;

    /** 참조됐으나 어떤 semantic table 에도 매핑되지 않은 table 식별자 (정렬). */
    private List<String> unresolvedTables;

    /** 관련 semantic layer subset (manifest shape). */
    private Map<String, Object> manifest;

    /** 전역 catalog 요약 ({@code [{name, tableName, description}]}). RELATED 가 아니면 null. */
    private List<Map<String, Object>> catalogSummary;
}
