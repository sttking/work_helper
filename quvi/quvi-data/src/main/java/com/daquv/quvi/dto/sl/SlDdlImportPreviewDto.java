package com.daquv.quvi.dto.sl;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SlDdlImportPreviewDto {
    private List<TablePreview> tables;
    /** 하나라도 있으면 가져오기는 통째로 거부된다. */
    private List<Refusal> refusals;
    /** CREATE TABLE·COMMENT ON 이 아니라 건너뛴 문장 수 (index, sequence, grant 등). */
    private int ignoredStatements;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TablePreview {
        private String tableName;
        private String schema;
        private String database;
        /** NEW: 만든다 · EXISTS: 그 Physical Table 을 가리키는 Semantic Table 이 이미 있어 건너뛴다. */
        private String status;
        private boolean hasComment;
        private List<ColumnPreview> columns;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ColumnPreview {
        private String columnName;
        /** DDL 에 적힌 type 원문. */
        private String declaredType;
        private String mappedType;
    }

    @Data
    @AllArgsConstructor
    @NoArgsConstructor
    public static class Refusal {
        private int statement;
        private String reason;
    }
}
