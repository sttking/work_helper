package com.daquv.quvi.dto.sl;

import lombok.Builder;
import lombok.Getter;

import java.util.List;

@Getter
@Builder
public class SchemaSyncResult {

    private final List<TableSyncResult> tables;
    private final int totalNewColumns;
    private final int totalRemovedColumns;
    private final int totalRemovedActive;
    private final int totalRemovedDeprecated;
    private final int totalTypeChanges;

    @Getter
    @Builder
    public static class TableSyncResult {
        private final Long tableId;
        private final String semanticTableName;
        private final String tableName;
        private final List<ColumnDiff> newColumns;
        private final List<ColumnDiff> removedColumns;
        private final List<ColumnDiff> typeChanges;
        private final String error;
    }

    @Getter
    @Builder
    public static class ColumnDiff {
        private final String columnName;
        private final String semanticColumnName;
        private final String physicalType;
        private final String definedType;
        /** Current ColumnVisibility (INCLUDED / EXCLUDED / DEPRECATED). Only set for removed semantic columns. */
        private final String visibility;
    }
}
