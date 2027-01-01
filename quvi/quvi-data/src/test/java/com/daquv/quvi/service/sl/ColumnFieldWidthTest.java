package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.SlColumnDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.io.SlExportImportService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — Semantic Column 의 이름(255)·label(500)·Key Name(200)은 UTF-8 바이트로 재어 저장 폭을 넘으면
 * DB 오류가 아니라 칸 이름이 있는 안내로 거절된다(편집). JSON import 는 그 칸만 건너뛰고 경고하며 나머지를 반영한다.
 * 이름에 점·대괄호가 들어가는 변경도 Expression·Join 이름과 같이 거절된다.
 */
@DisplayName("Semantic Column — 이름·label·Key Name 폭")
class ColumnFieldWidthTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private SlVersionService versionService;
    @Autowired private SemanticLayerService semanticLayerService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;

    private LayerVersion branch;
    private SemanticColumn column;

    @BeforeEach
    void setUp() {
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "init");
        branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID),
                "width-" + UUID.randomUUID().toString().substring(0, 6), "width", "tester");
        SemanticTable table = tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("Orders").tableName("t_orders").build());
        column = columnRepository.save(SemanticColumn.builder()
                .versionId(branch.getVersionId()).tableId(table.getTableId())
                .name("amount").column("amount").type("numeric")
                .visibility(ColumnVisibility.INCLUDED).build());
    }

    @Test
    @DisplayName("편집: 한글 86자 이름·167자 label·67자 Key Name 은 칸 이름과 한도를 말하며 거절된다")
    void overlongFieldsAreRefusedWithTheFieldNamed() {
        assertThatThrownBy(() -> edit("가".repeat(86), null, null, null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("UTF-8 255바이트");
        assertThatThrownBy(() -> edit(null, "가".repeat(167), null, null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("label").hasMessageContaining("UTF-8 500바이트");
        assertThatThrownBy(() -> edit(null, null, "가".repeat(67), null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Encryption Key Name").hasMessageContaining("UTF-8 200바이트");
        assertThatThrownBy(() -> edit(null, null, null, "가".repeat(67)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("Decryption Key Name").hasMessageContaining("UTF-8 200바이트");
    }

    @Test
    @DisplayName("편집: 한도 안의 한글 이름·label 은 저장된다")
    void fieldsWithinTheLimitAreSaved() {
        edit("가".repeat(85), "가".repeat(166), null, null);

        SemanticColumn saved = reload();
        assertThat(saved.getName()).isEqualTo("가".repeat(85));
        assertThat(saved.getLabel()).isEqualTo("가".repeat(166));
    }

    @Test
    @DisplayName("편집: 인용 문법과 부딪히는 글자가 든 새 이름은 거절되고, 저장된 이름을 그대로 둔 저장은 막지 않는다")
    void renameToACitationBreakingNameIsRefused() {
        assertThatThrownBy(() -> edit("a.b", null, null, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> edit("x]", null, null, null)).isInstanceOf(BusinessException.class);

        edit("amount", "금액", null, null);
        assertThat(reload().getLabel()).isEqualTo("금액");
    }

    @Test
    @DisplayName("import: 넘치는 이름·label·Key Name 은 그 칸만 건너뛰고 경고하며 나머지는 반영한다")
    @SuppressWarnings("unchecked")
    void importSkipsOnlyTheOverlongFields() {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", "가".repeat(86));
        entry.put("column", "amount");
        entry.put("label", "가".repeat(167));
        entry.put("encKey", "가".repeat(67));
        entry.put("decKey", "가".repeat(67));
        entry.put("description", "주문 금액");
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("name", "Orders");
        table.put("tableName", "t_orders");
        table.put("columns", List.of(entry));

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                Map.of("tables", List.of(table)), ExportScope.SL);

        SemanticColumn saved = reload();
        assertThat(saved.getName()).isEqualTo("amount");
        assertThat(saved.getLabel()).isNull();
        assertThat(saved.hasKeyName()).isFalse();
        assertThat((List<String>) summary.get("warnings")).anyMatch(w -> w.contains("이름을 바꾸지 않았다"))
                .anyMatch(w -> w.contains("label 을 바꾸지 않았다"))
                .anyMatch(w -> w.contains("Encryption Key Name 을 정하지 않았다"))
                .anyMatch(w -> w.contains("Decryption Key Name 을 정하지 않았다"));
    }

    private void edit(String name, String label, String encKey, String decKey) {
        SlColumnDto dto = new SlColumnDto();
        dto.setName(name);
        dto.setLabel(label);
        dto.setEncKey(encKey);
        dto.setDecKey(decKey);
        semanticLayerService.updateColumn(branch.getVersionId(), column.getColumnId(), dto, false);
    }

    private SemanticColumn reload() {
        return columnRepository.findById(new SemanticColumn.PK(column.getColumnId(), column.getVersionId()))
                .orElseThrow();
    }
}
