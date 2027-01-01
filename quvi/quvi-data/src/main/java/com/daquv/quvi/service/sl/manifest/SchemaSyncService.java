package com.daquv.quvi.service.sl.manifest;

import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.dto.sl.SchemaSyncResult;
import com.daquv.quvi.dto.sl.SchemaSyncResult.ColumnDiff;
import com.daquv.quvi.dto.sl.SchemaSyncResult.TableSyncResult;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.universe.UniverseService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class SchemaSyncService {

    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;
    private final InformationSchemaService informationSchemaService;
    private final UniverseService universeService;

    /**
     * 대조 상대는 <b>각 semantic table 이 가리키는 소스</b>다. 화면에 열려 있는 연결 하나로 전부 대조하면, 다른
     * 소스의 semantic table 은 그 연결에서 테이블이 안 잡혀 <b>모든 컬럼이 "사라진 컬럼"</b>으로 보고된다 —
     * 예외가 아니라 빈 조회 결과라서 정상적인 결과의 모양을 하고 있다.
     */
    public SchemaSyncResult syncCheck(Long versionId) {
        List<SemanticTable> semanticTables = tableRepository.findByVersionIdOrderByNameAsc(versionId);
        Map<Long, DbSource> connectionByBinding = new HashMap<>();
        List<TableSyncResult> tableResults = new ArrayList<>();
        int totalNew = 0;
        int totalRemovedActive = 0;
        int totalRemovedDeprecated = 0;
        int totalTypeChanges = 0;

        for (SemanticTable semanticTable : semanticTables) {
            DbSource connection = connectionByBinding.computeIfAbsent(semanticTable.getUniverseSourceId(),
                    binding -> universeService.dbConnectionForBinding(binding).orElse(null));
            TableSyncResult result;
            if (connection == null) {
                result = unchecked(semanticTable, "이 Semantic Table 이 가리키는 DB Source 를 찾을 수 없습니다");
            } else if (!DbSource.catalogCovered(semanticTable.getDbName(), connection.readCatalog())) {
                // 컬럼 조회는 연결의 catalog 만 본다 — 다른 catalog 의 테이블은 빈 목록으로 돌아와 "전부 사라짐"이 된다.
                result = unchecked(semanticTable, "이 Semantic Table 의 catalog 는 DB Source 가 읽는 catalog 가 아니라 대조하지 못했습니다");
            } else {
                result = checkTable(semanticTable, connection.getId());
            }
            tableResults.add(result);
            if (result.getError() == null) {
                totalNew += result.getNewColumns().size();
                for (ColumnDiff diff : result.getRemovedColumns()) {
                    if (ColumnVisibility.DEPRECATED.name().equals(diff.getVisibility())) {
                        totalRemovedDeprecated++;
                    } else {
                        totalRemovedActive++;
                    }
                }
                totalTypeChanges += result.getTypeChanges().size();
            }
        }

        return SchemaSyncResult.builder()
                .tables(tableResults)
                .totalNewColumns(totalNew)
                .totalRemovedColumns(totalRemovedActive + totalRemovedDeprecated)
                .totalRemovedActive(totalRemovedActive)
                .totalRemovedDeprecated(totalRemovedDeprecated)
                .totalTypeChanges(totalTypeChanges)
                .build();
    }

    /** 대조하지 못한 semantic table 은 그 한 건만 error 로 남긴다 — 나머지 semantic table 의 대조까지 같이 죽이지 않는다. */
    private TableSyncResult unchecked(SemanticTable semanticTable, String reason) {
        return TableSyncResult.builder()
                .tableId(semanticTable.getTableId())
                .semanticTableName(semanticTable.getName())
                .tableName(semanticTable.getTableName())
                .newColumns(List.of())
                .removedColumns(List.of())
                .typeChanges(List.of())
                .error(reason)
                .build();
    }

    private TableSyncResult checkTable(SemanticTable semanticTable, Long connectionId) {
        try {
            List<DbColumnMetadataDto> dbColumns = informationSchemaService.getColumns(
                    connectionId, semanticTable.getTableName(), semanticTable.getSchemaName());
            // 빈 컬럼 목록은 실패와 구별되지 않는다(권한 회수·이름 변경으로 안 보이는 테이블에도 빈 목록이 온다).
            // "안 보임"을 "모든 컬럼이 사라짐"으로 세지 않는다.
            if (dbColumns == null || dbColumns.isEmpty()) {
                return unchecked(semanticTable, "이 Semantic Table 의 Physical Table 에서 컬럼을 읽지 못해 대조하지 못했습니다");
            }

            List<SemanticColumn> semanticColumns = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(semanticTable.getVersionId(), semanticTable.getTableId());

            // Build maps: lowercase column → semantic column, lowercase column → dbColumn
            Map<String, SemanticColumn> semanticColumnByColumn = new HashMap<>();
            for (SemanticColumn el : semanticColumns) {
                String col = el.getColumn();
                if (col != null && !col.isBlank()) {
                    semanticColumnByColumn.put(col.toLowerCase(Locale.ROOT), el);
                }
            }

            Map<String, DbColumnMetadataDto> dbColumnByName = new HashMap<>();
            for (DbColumnMetadataDto col : dbColumns) {
                dbColumnByName.put(col.getColumnName().toLowerCase(Locale.ROOT), col);
            }

            List<ColumnDiff> newColumns = new ArrayList<>();
            List<ColumnDiff> removedColumns = new ArrayList<>();
            List<ColumnDiff> typeChanges = new ArrayList<>();

            // DB columns not in semantic layer → newColumns
            for (DbColumnMetadataDto col : dbColumns) {
                String colKey = col.getColumnName().toLowerCase(Locale.ROOT);
                if (!semanticColumnByColumn.containsKey(colKey)) {
                    newColumns.add(ColumnDiff.builder()
                            .columnName(col.getColumnName())
                            .physicalType(col.getMappedType())
                            .build());
                }
            }

            // Semantic layer semantic columns not in DB → removedColumns
            for (SemanticColumn el : semanticColumns) {
                String col = el.getColumn();
                if (col != null && !col.isBlank() && !dbColumnByName.containsKey(col.toLowerCase(Locale.ROOT))) {
                    removedColumns.add(ColumnDiff.builder()
                            .columnName(col)
                            .semanticColumnName(el.getName())
                            .definedType(el.getType())
                            .visibility(el.getVisibility() != null ? el.getVisibility().name() : null)
                            .build());
                }
            }

            // Both exist but type mismatch → typeChanges
            for (SemanticColumn el : semanticColumns) {
                String col = el.getColumn();
                if (col == null || col.isBlank()) continue;
                DbColumnMetadataDto dbCol = dbColumnByName.get(col.toLowerCase(Locale.ROOT));
                if (dbCol != null && el.getType() != null && dbCol.getMappedType() != null
                        && !el.getType().equalsIgnoreCase(dbCol.getMappedType())) {
                    typeChanges.add(ColumnDiff.builder()
                            .columnName(dbCol.getColumnName())
                            .semanticColumnName(el.getName())
                            .physicalType(dbCol.getMappedType())
                            .definedType(el.getType())
                            .build());
                }
            }

            return TableSyncResult.builder()
                    .tableId(semanticTable.getTableId())
                    .semanticTableName(semanticTable.getName())
                    .tableName(semanticTable.getTableName())
                    .newColumns(newColumns)
                    .removedColumns(removedColumns)
                    .typeChanges(typeChanges)
                    .build();

        } catch (Exception e) {
            log.warn("Schema sync check failed for semantic table '{}' (table '{}'): {}",
                    semanticTable.getName(), semanticTable.getTableName(), e.getMessage());
            return TableSyncResult.builder()
                    .tableId(semanticTable.getTableId())
                    .semanticTableName(semanticTable.getName())
                    .tableName(semanticTable.getTableName())
                    .newColumns(List.of())
                    .removedColumns(List.of())
                    .typeChanges(List.of())
                    .error(AgentExceptions.userMessage(e, AgentExceptions.currentReferenceId()))
                    .build();
        }
    }
}
