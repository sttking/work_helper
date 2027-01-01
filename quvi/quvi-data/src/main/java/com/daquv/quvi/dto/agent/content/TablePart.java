package com.daquv.quvi.dto.agent.content;

import java.util.List;
import java.util.Map;

import com.daquv.quvi.dto.query.ColumnMetadata;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * SQL 결과 테이블 part. web_quvi {@code TableContent}/{@code MetaDataSection} 의 필드와 1:1 의미 정렬:
 * {@code sql_query}, {@code column_metadata}, {@code rows}(= rawData, nullable), {@code row_count}
 * (= total_rows), {@code workflow_id}(lazy fetch 핸들).
 *
 * <p>{@code rows} 가 null 이면 클라이언트는 {@code workflowId} 로 lazy fetch — web_quvi 가 이미 쓰는 모델.</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public final class TablePart implements ContentPart {

    @Builder.Default
    private String dataType = "table";
    private String sqlQuery;
    private List<ColumnMetadata> columnMetadata;
    private List<Map<String, Object>> rows;
    private Integer rowCount;
    private String workflowId;

    // sqlQuery 의 절별 분해 + 한글 라벨 (표시 전용 파생). optional —
    // 없으면(null) 클라이언트는 기존 SQL 표시로 동작 (additive, forward-compat). 스키마
    // 미동결이라 느슨한 JsonNode — 실사용 검증 후 typed 승격.
    private JsonNode queryBreakdown;

    @Override
    public String getDataType() {
        return dataType;
    }
}
