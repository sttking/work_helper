package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.dto.sl.SlColumnDto;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Display Type 은 의미 축이라 Branch 에서 정한 값(지정 해제 포함)이 merge 해야 main 에
 *          반영되고, 어휘 밖의 값은 저장되지 않으며, JSON import 의 키 부재는 지정을 지우지 않는다.
 *
 * Rule: SL-I19, SL-IDT3
 */
@DisplayName("요소 Display Type — 편집·merge·export/import")
class SlColumnDisplayTypeTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private SemanticLayerService semanticLayerService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;

    private static final Integer DB_CONN_ID = 1;
    private static final String COLUMN = "tr_dt";

    @Test
    @DisplayName("Branch 에서 정한 Display Type 은 merge 전에는 main 에 없고, merge 하면 main 에 있다 — 해제도 같다")
    void displayTypeTravelsThroughMerge() {
        Fixture f = fixture(null);

        update(f.branch(), "DATE");
        assertThat(element(f.branch()).getDisplayType()).as("어휘로 정규화돼 저장").isEqualTo("date");
        assertThat(element(f.main()).getDisplayType()).as("merge 전 main 은 그대로").isNull();

        LayerVersion newMain = mergeService.merge("tester", f.branch().getVersionId());
        assertThat(element(newMain).getDisplayType()).isEqualTo("date");

        LayerVersion next = branchOf("dt-clear");
        update(next, "");
        LayerVersion cleared = mergeService.merge("tester", next.getVersionId());
        assertThat(element(cleared).getDisplayType()).isNull();
    }

    @Test
    @DisplayName("어휘 밖의 Display Type 은 저장을 거부한다")
    void outOfVocabularyIsRejected() {
        Fixture f = fixture(null);
        SlColumnDto dto = new SlColumnDto();
        dto.setDisplayType("yyyymmdd");

        assertThatThrownBy(() -> semanticLayerService.updateColumn(
                f.branch().getVersionId(), element(f.branch()).getColumnId(), dto, false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("export 에 실리고, import 는 키 부재면 유지·null 이면 해제한다")
    void exportImportCarriesDisplayType() {
        Fixture f = fixture("time");

        Map<String, Object> exported = exportImportService.exportVersion(f.branch().getVersionId(), ExportScope.SL);
        Map<String, Object> exportedColumn = firstColumn(exported);
        assertThat(exportedColumn).containsEntry("displayType", "time");

        exportedColumn.remove("displayType");
        exportImportService.mergeImport(f.branch().getVersionId(), exported, ExportScope.SL);
        assertThat(element(f.branch()).getDisplayType()).as("옛 export 는 지정을 지우지 않는다").isEqualTo("time");

        exportedColumn.put("displayType", null);
        exportImportService.mergeImport(f.branch().getVersionId(), exported, ExportScope.SL);
        assertThat(element(f.branch()).getDisplayType()).isNull();
    }

    // ===== fixtures =====

    private record Fixture(LayerVersion main, LayerVersion branch) {}

    private Fixture fixture(String displayType) {
        LayerVersion main = versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "init");
        SemanticTable m = tableRepository.save(SemanticTable.builder()
                .versionId(main.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("Trades")
                .tableName("t_trades")
                .build());
        columnRepository.save(SemanticColumn.builder()
                .versionId(m.getVersionId())
                .tableId(m.getTableId())
                .name(COLUMN)
                .column(COLUMN)
                .label("거래일자")
                .type("varchar")
                .displayType(displayType)
                .visibility(ColumnVisibility.INCLUDED)
                .build());
        return new Fixture(main, branchOf("dt"));
    }

    private LayerVersion branchOf(String prefix) {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        return versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), prefix + "-" + suffix, "display type", "tester");
    }

    private void update(LayerVersion version, String displayType) {
        SlColumnDto dto = new SlColumnDto();
        dto.setDisplayType(displayType);
        semanticLayerService.updateColumn(version.getVersionId(), element(version).getColumnId(), dto, false);
        columnRepository.flush();
    }

    private SemanticColumn element(LayerVersion version) {
        SemanticTable m = tableRepository.findByVersionIdAndName(version.getVersionId(), "Trades").orElseThrow();
        return columnRepository.findByVersionIdAndTableIdOrderByNameAsc(version.getVersionId(), m.getTableId()).stream()
                .filter(e -> COLUMN.equalsIgnoreCase(e.getColumn()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("element not found: " + COLUMN));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> firstColumn(Map<String, Object> exported) {
        List<Map<String, Object>> models = (List<Map<String, Object>>) exported.get("tables");
        return ((List<Map<String, Object>>) models.get(0).get("columns")).get(0);
    }
}
