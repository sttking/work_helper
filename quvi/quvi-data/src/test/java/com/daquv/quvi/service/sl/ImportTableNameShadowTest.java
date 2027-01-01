package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticTableRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — JSON import 가 물리 tableName 으로 붙인 Semantic Table 에 payload 의 이름을 줄 때도,
 * 그 이름이 다른 Semantic Table 의 실제 테이블 이름을 가리면 저장하지 않는다.
 *
 * Rule: SL-I5
 */
@DisplayName("JSON import — Semantic Table 이름은 다른 Semantic Table 의 실제 테이블 이름을 가릴 수 없다")
class ImportTableNameShadowTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private SlVersionService versionService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private SemanticTableRepository tableRepository;

    @Test
    @DisplayName("payload 이름이 다른 Semantic Table 의 실제 테이블 이름이면 이름은 그대로 두고 warning")
    void renameThatShadowsAnotherPhysicalTable_isNotSaved() {
        LayerVersion branch = branch();
        SemanticTable orders = table(branch, "orders", "t_orders");
        table(branch, "items", "t_items");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payload(tableJson("t_items", "t_orders", "주문")), ExportScope.SL);

        SemanticTable reloaded = reload(orders);
        assertThat(reloaded.getName()).isEqualTo("orders");
        assertThat(reloaded.getDescription()).isEqualTo("주문");
        assertThat(warnings(summary)).anyMatch(w -> w.contains("t_items") && w.contains("orders"));
    }

    @Test
    @DisplayName("겹치지 않는 payload 이름은 tableName 으로 붙은 Semantic Table 에 저장된다")
    void renameWithoutOverlap_isSaved() {
        LayerVersion branch = branch();
        SemanticTable orders = table(branch, "orders", "t_orders");
        table(branch, "items", "t_items");

        exportImportService.mergeImport(branch.getVersionId(),
                payload(tableJson("sales_orders", "t_orders", null)), ExportScope.SL);

        assertThat(reload(orders).getName()).isEqualTo("sales_orders");
    }

    private LayerVersion branch() {
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        return versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "shadow-import", "import", "tester");
    }

    private SemanticTable table(LayerVersion version, String name, String tableName) {
        return tableRepository.save(SemanticTable.builder()
                .versionId(version.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name(name)
                .tableName(tableName)
                .build());
    }

    private SemanticTable reload(SemanticTable table) {
        return tableRepository.findById(new SemanticTable.PK(table.getTableId(), table.getVersionId())).orElseThrow();
    }

    private static Map<String, Object> tableJson(String name, String tableName, String description) {
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("name", name);
        table.put("tableName", tableName);
        if (description != null) table.put("description", description);
        return table;
    }

    private static Map<String, Object> payload(Map<String, Object> table) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tables", List.of(table));
        return payload;
    }

    @SuppressWarnings("unchecked")
    private static List<String> warnings(Map<String, Object> summary) {
        Object w = summary.get("warnings");
        return w == null ? List.of() : (List<String>) w;
    }
}
