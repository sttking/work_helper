package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.AccessRuleType;
import com.daquv.quvi.entity.ColumnAdditivity;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticAccessRule;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.io.SlExportImportService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — JSON import 는 Semantic Column 의 읽지 못하는 additivity·Notation·Display Type 과 Access Rule 의
 * 저장 폭을 넘는 설명을 그 칸만 건너뛰고 Semantic Table·Semantic Column 을 짚어 경고하며, 나머지는 반영한다.
 * 한 칸 때문에 가져오기 전체가 롤백되지 않는다.
 */
@DisplayName("JSON import — 읽지 못하는 칸은 그 칸만 건너뛴다")
class ImportSkipsAnUnreadableFieldTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private SemanticAccessRuleRepository accessRuleRepository;
    @Autowired private DbSourceRepository dbSourceRepository;

    @Test
    @DisplayName("모르는 additivity·잘못된 Notation·Display Type·600바이트 Access Rule 설명이 든 파일도 경고와 함께 들어온다")
    @SuppressWarnings("unchecked")
    void unreadableFieldsAreSkippedWithAWarning() {
        // 가져오기는 화면 저장과 같은 등록 거부를 지난다 — probe 가 돌 DB Source 가 있어야 한다.
        Integer connectionId = dbSourceRepository.save(DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("localhost").port(5432).databaseName("orders").status("ACTIVE").build()).getId().intValue();
        versionService.createVersionForUniverse(universeIdFor(connectionId), "init");
        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(connectionId),
                "unreadable-" + UUID.randomUUID().toString().substring(0, 6), "unreadable", "tester");
        SemanticTable table = tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId())
                .universeSourceId(universeSourceIdFor(connectionId))
                .name("Orders").tableName("t_orders").build());
        SemanticColumn column = columnRepository.save(SemanticColumn.builder()
                .versionId(branch.getVersionId()).tableId(table.getTableId())
                .name("amount").column("amount").type("numeric")
                .additivity(ColumnAdditivity.ADDITIVE).notation("####-##").displayType("date")
                .visibility(ColumnVisibility.INCLUDED).build());

        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", "amount");
        entry.put("column", "amount");
        entry.put("label", "주문 금액");
        entry.put("additivity", "SUM");
        entry.put("notation", "abc");
        entry.put("displayType", "money");
        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("ruleType", "COLUMN");
        rule.put("enforcement", "MANDATORY");
        rule.put("expression", "{{cols}}");
        rule.put("description", "가".repeat(200));
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("name", "Orders");
        model.put("tableName", "t_orders");
        model.put("columns", List.of(entry));
        model.put(AccessRuleType.MANIFEST_KEY, List.of(rule));

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                Map.of("tables", List.of(model)), ExportScope.SL);

        SemanticColumn saved = columnRepository.findById(
                new SemanticColumn.PK(column.getColumnId(), column.getVersionId())).orElseThrow();
        assertThat(saved.getLabel()).isEqualTo("주문 금액");
        assertThat(saved.getAdditivity()).isEqualTo(ColumnAdditivity.ADDITIVE);
        assertThat(saved.getNotation()).isEqualTo("####-##");
        assertThat(saved.getDisplayType()).isEqualTo("date");
        List<SemanticAccessRule> rules = accessRuleRepository.findByVersionIdAndTableIdOrderByAccessRuleIdAsc(
                branch.getVersionId(), table.getTableId());
        assertThat(rules).singleElement().satisfies(r -> {
            assertThat(r.getExpression()).isEqualTo("{{cols}}");
            assertThat(r.getDescription()).isNull();
        });
        assertThat((List<String>) summary.get("warnings"))
                .anyMatch(w -> w.contains("'Orders'") && w.contains("'amount'") && w.contains("additivity")
                        && w.contains("SUM"))
                .anyMatch(w -> w.contains("'Orders'") && w.contains("'amount'") && w.contains("Notation")
                        && w.contains("abc"))
                .anyMatch(w -> w.contains("'Orders'") && w.contains("'amount'") && w.contains("Display Type")
                        && w.contains("money"))
                .anyMatch(w -> w.contains("'Orders'") && w.contains("Access Rule 의 설명"));
    }
}
