package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.entity.ColumnAdditivity;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: boundary — export → import 왕복에서 가산성이 보존되고, 키를 비워 보내면 미선언으로 돌아간다.
 *          가산성은 import-from-db 가 채워 주지 않는 유일한 요소 축이라, JSON 왕복이 깨지면 저작이
 *          배포 사이를 건너지 못한다.
 *
 * Rule: SL-I16
 */
@DisplayName("요소 가산성 export/import 왕복")
class SlColumnAdditivityRoundTripTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;

    private static final Integer DB_CONN_ID = 1;

    @Test
    @DisplayName("선언된 가산성은 export 에 실리고 import 로 그대로 돌아온다")
    void additivity_survivesExportImport() {
        LayerVersion branch = createBranchWithColumn("Orders", "t_orders", "balance", ColumnAdditivity.SEMI_ADDITIVE);

        Map<String, Object> exported = exportImportService.exportVersion(branch.getVersionId(), ExportScope.SL);
        Map<String, Object> element = firstColumn(exported);
        assertThat(element.get("additivity")).isEqualTo("SEMI_ADDITIVE");

        // 다른 값으로 바꾼 뒤 export 본을 다시 들이면 원래 값으로 돌아온다.
        SemanticColumn stored = findColumn(branch.getVersionId(), "balance");
        stored.updateAdditivity("NON_ADDITIVE");
        columnRepository.save(stored);

        exportImportService.mergeImport(branch.getVersionId(), exported, ExportScope.SL);
        assertThat(findColumn(branch.getVersionId(), "balance").getAdditivity())
                .isEqualTo(ColumnAdditivity.SEMI_ADDITIVE);
    }

    @Test
    @DisplayName("payload 가 additivity 를 null 로 보내면 미선언으로 돌아가고, 키가 없으면 그대로다")
    void additivity_nullClearsAndAbsentKeeps() {
        LayerVersion branch = createBranchWithColumn("Orders", "t_orders", "balance", ColumnAdditivity.ADDITIVE);

        Map<String, Object> exported = exportImportService.exportVersion(branch.getVersionId(), ExportScope.SL);
        Map<String, Object> element = firstColumn(exported);

        element.remove("additivity");
        exportImportService.mergeImport(branch.getVersionId(), exported, ExportScope.SL);
        assertThat(findColumn(branch.getVersionId(), "balance").getAdditivity()).isEqualTo(ColumnAdditivity.ADDITIVE);

        element.put("additivity", null);
        exportImportService.mergeImport(branch.getVersionId(), exported, ExportScope.SL);
        assertThat(findColumn(branch.getVersionId(), "balance").getAdditivity()).isNull();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> firstColumn(Map<String, Object> exported) {
        List<Map<String, Object>> models = (List<Map<String, Object>>) exported.get("tables");
        return ((List<Map<String, Object>>) models.get(0).get("columns")).get(0);
    }

    private LayerVersion createBranchWithColumn(String modelName, String tableName, String column,
                                                 ColumnAdditivity additivity) {
        LayerVersion main = versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "init");
        SemanticTable m = tableRepository.save(SemanticTable.builder()
                .versionId(main.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name(modelName)
                .tableName(tableName)
                .build());
        columnRepository.save(SemanticColumn.builder()
                .versionId(m.getVersionId())
                .tableId(m.getTableId())
                .name(column)
                .column(column)
                .type("number")
                .visibility(ColumnVisibility.INCLUDED)
                .additivity(additivity)
                .build());
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        return versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "additivity-" + suffix, "additivity test", "tester");
    }

    private SemanticColumn findColumn(Long versionId, String column) {
        SemanticTable m = tableRepository.findByVersionIdAndName(versionId, "Orders").orElseThrow();
        return columnRepository.findByVersionIdAndTableIdOrderByNameAsc(versionId, m.getTableId()).stream()
                .filter(e -> column.equalsIgnoreCase(e.getColumn()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("element not found: " + column));
    }
}
