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
public class SlImportPreviewDto {

    private Summary summary;
    private List<TablePreview> tables;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Summary {
        private int newTables;
        private int updateTables;
        private int unchangedTables;
        private int newColumns;
        private int skippedColumns;
        private int deprecatedColumns;
        private int commentChanges;
        /** 기록이 없어 이번 import 가 기준점을 세우는 기존 semantic table 수 — 다른 변경이 없어도 import 할 일이다. */
        private int untrackedTables;
        private int cascadeExpressions;
        private int cascadeJoins;
        private int cascadeTests;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class TablePreview {
        private String tableName;
        private String semanticTableName;
        /** NEW 상태에서 DB table comment를 propagate한 description. UPDATE/UNCHANGED는 null. */
        private String tableDescription;
        private String status;
        /** NEW 인데 만들 이름을 이미 쓰는 것이 있으면 그 까닭 — 하나라도 있으면 가져오기는 통째로 거부된다. */
        private String nameRefusal;
        private List<ColumnPreview> newColumns;
        private List<ColumnPreview> existingSemanticColumns;
        private List<DeprecatedPreview> deprecatedColumns;
        private List<CommentChange> commentChanges;
        private boolean commentTrackingStarts;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CommentChange {
        /** 계약: null 이면 table comment 의 변경이다. */
        private String columnName;
        private String previousComment;
        private String currentComment;
        /** 지금 SL 에 있는 description — comment 와 나란히 보고 어긋났는지 사람이 판정한다. */
        private String description;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ColumnPreview {
        private String columnName;
        private String semanticColumnName;
        private String visibility;
        private String dataType;
        private String description;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DeprecatedPreview {
        private Long columnId;
        private String columnName;
        private String semanticColumnName;
        private String currentVisibility;
        private String dataType;
        private int cascadeExpressions;
        private int cascadeJoins;
        private int cascadeTests;
    }
}
