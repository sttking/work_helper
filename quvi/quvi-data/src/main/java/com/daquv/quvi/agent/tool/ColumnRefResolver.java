package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.SemanticIdentityHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * 도구 입력의 column 참조를 semantic column 으로 해석한다. 이름은 semantic 이름도 physical 이름도 받는다 — 해석은
 * {@link SemanticIdentityHelper} 에 위임한다(table 은 semantic 이름 우선, column 은 physical 이름 우선).
 * "TableName.columnName" 은 그 table 안에서, column 이름만이면 version 의 모든 table 을 훑어 하나일 때만 쓴다.
 */
final class ColumnRefResolver {

    private ColumnRefResolver() {
    }

    /**
     * {@code semanticTableName} 은 semantic table 이름이다 — 입력이 physical 이름이어도 응답은 semantic 이름으로 말한다.
     * {@code notFound} 는 이름만 준 입력이 어느 table 에도 없을 때만 true 다 — 결과 alias 처럼 Semantic Layer 밖의
     * 이름일 수 있어 호출자가 실패로 볼지 정한다. table 을 붙인 입력이 빗나가면 그건 오류다.
     */
    record Resolved(SemanticColumn column, String semanticTableName, String error, boolean notFound,
                    boolean ambiguous) {

        boolean ok() {
            return column != null;
        }

        String displayName() {
            return semanticTableName + "." + column.getName();
        }
    }

    static Resolved resolve(SemanticTableRepository tableRepository, SemanticColumnRepository columnRepository,
                            Long versionId, String input) {
        int dot = input.indexOf('.');
        if (dot > 0 && dot < input.length() - 1) {
            String tableRef = input.substring(0, dot);
            String columnRef = input.substring(dot + 1);
            Optional<SemanticTable> tableOpt = SemanticIdentityHelper.resolveTable(tableRepository, versionId, tableRef);
            if (tableOpt.isEmpty()) {
                return failure(ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Table not found: " + tableRef));
            }
            SemanticTable table = tableOpt.get();
            Optional<SemanticColumn> columnOpt = SemanticIdentityHelper.resolveColumn(
                    columnRepository, versionId, table.getTableId(), columnRef);
            if (columnOpt.isEmpty()) {
                return failure(ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                        "Column not found: " + tableRef + "." + columnRef));
            }
            return new Resolved(columnOpt.get(), table.getName(), null, false, false);
        }

        List<Resolved> matches = everyTable(tableRepository, columnRepository, versionId, input);
        if (matches.isEmpty()) {
            return new Resolved(null, null,
                    ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Column not found: " + input), true, false);
        }
        if (matches.size() > 1) {
            String tables = matches.stream().map(Resolved::semanticTableName).collect(Collectors.joining(", "));
            return new Resolved(null, null, ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "Ambiguous column '" + input + "' — exists in [" + tables
                            + "]. Qualify as TableName." + input), false, true);
        }
        return matches.get(0);
    }

    /** 이름만 준 column 이 있는 모든 semantic table 의 semantic column. table 을 붙인 입력은 받지 않는다. */
    static List<Resolved> everyTable(SemanticTableRepository tableRepository,
                                     SemanticColumnRepository columnRepository, Long versionId, String column) {
        Map<Long, SemanticColumn> byTableId =
                SemanticIdentityHelper.resolveColumnInEveryTable(columnRepository, versionId, column);
        List<Resolved> matches = new ArrayList<>();
        if (byTableId.isEmpty()) {
            return matches;
        }
        for (SemanticTable table : tableRepository.findByVersionIdOrderByNameAsc(versionId)) {
            SemanticColumn semanticColumn = byTableId.get(table.getTableId());
            if (semanticColumn != null) {
                matches.add(new Resolved(semanticColumn, table.getName(), null, false, false));
            }
        }
        return matches;
    }

    /**
     * 이 semantic column 의 Column Label 저장소 키들, 캐시 lookup 이 읽는 순서대로. INCLUDED semantic column 으로
     * 되짚어지는 결과 열의 행은 그 semantic column 이름으로 저장돼 있고 lookup 은 그다음 header 를 본다 — 물리 column 은 header
     * 가 물리 이름이던 행의 자리다. EXCLUDED·DEPRECATED 는 해소가 건너뛰어 header 인 물리 column 만 키다.
     */
    static List<String> storeKeys(SemanticColumn column) {
        String physical = column.getColumn();
        String name = column.getName();
        if (column.getVisibility() != ColumnVisibility.INCLUDED || name == null || name.isBlank()
                || name.equalsIgnoreCase(physical)) {
            return List.of(physical);
        }
        return List.of(name, physical);
    }

    private static Resolved failure(String error) {
        return new Resolved(null, null, error, false, false);
    }
}
