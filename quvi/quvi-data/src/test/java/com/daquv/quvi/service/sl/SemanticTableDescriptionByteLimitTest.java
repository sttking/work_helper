package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.dto.sl.SlTableDto;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SemanticTableRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — Semantic Table 설명은 UTF-8 4000바이트까지 받는다. 컬럼 폭이 바이트인 DB(Oracle)에서도 받은 설명이
 * 저장에서 터지지 않는 길이다 — 한글은 1333자까지. 화면·agent 의 만들기·수정은 DB 오류(500)가 아니라 길이 안내로 거절하고,
 * JSON 가져오기는 그 설명만 건너뛰고 나머지를 반영한다.
 */
class SemanticTableDescriptionByteLimitTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String KOREAN_FITS = "가".repeat(1333);
    private static final String KOREAN_OVER = "가".repeat(1334);

    @Autowired private SemanticLayerService semanticLayerService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private SlVersionService versionService;
    @Autowired private SemanticTableRepository tableRepository;

    private Long branchId;
    private SemanticTable orders;

    @BeforeEach
    void setUp() {
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        LayerVersion branch = versionService.createBranchForUniverse(
                universeIdFor(DB_CONN_ID), "tester/desc-width", "설명 폭", "tester");
        branchId = branch.getVersionId();
        orders = tableRepository.save(SemanticTable.builder()
                .versionId(branchId)
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("orders")
                .tableName("orders")
                .description("주문")
                .build());
    }

    @Test
    void 한글_1334자_설명의_만들기와_수정은_거절된다() {
        assertThatThrownBy(() -> semanticLayerService.createTable(branchId, dto("items", "items", KOREAN_OVER)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Semantic Table 설명").hasMessageContaining("UTF-8 4000바이트");
        assertThatThrownBy(() -> semanticLayerService.updateTable(branchId, orders.getTableId(),
                dto("orders", "orders", KOREAN_OVER), true))
                .isInstanceOf(BusinessException.class).hasMessageContaining("UTF-8 4000바이트");

        assertThat(reload().getDescription()).isEqualTo("주문");
    }

    @Test
    void 한글_1333자_설명은_저장된다() {
        semanticLayerService.updateTable(branchId, orders.getTableId(), dto("orders", "orders", KOREAN_FITS), true);

        assertThat(reload().getDescription()).isEqualTo(KOREAN_FITS);
    }

    @Test
    void JSON_가져오기는_넘치는_설명만_건너뛰고_나머지를_반영한다() {
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("name", "sales_orders");
        table.put("tableName", "orders");
        table.put("description", KOREAN_OVER);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tables", List.of(table));

        Map<String, Object> summary = exportImportService.mergeImport(branchId, payload, ExportScope.SL);

        SemanticTable reloaded = reload();
        assertThat(reloaded.getDescription()).isEqualTo("주문");
        assertThat(reloaded.getName()).isEqualTo("sales_orders");
        assertThat(summary.get("warnings")).asList().anyMatch(w -> String.valueOf(w).contains("4000바이트"));
    }

    private SemanticTable reload() {
        return tableRepository.findById(new SemanticTable.PK(orders.getTableId(), branchId)).orElseThrow();
    }

    private static SlTableDto dto(String name, String tableName, String description) {
        SlTableDto dto = new SlTableDto();
        dto.setName(name);
        dto.setTableName(tableName);
        dto.setDescription(description);
        return dto;
    }
}
