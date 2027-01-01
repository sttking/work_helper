package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.AgentCustomContextStatus;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: invariant — SL import 의 *backward read compatibility* contract. 운영자가 SMQ 시대 ~
 *          v1.6.0 사이에 export 한 legacy JSON 을 새 quvi-data 가 거부하지 않고 *읽어서 정규화* 한다.
 *          (의도된 비대칭: export 는 항상 최신 형식, import 만 양방향 호환.)
 *          잠그는 매핑 (legacy → 현재):
 *            (1) `elementType="VISIBLE"` → `INCLUDED` (v1.6.1 의 4-way → 2-way 통합 후 의미 보존)
 *            (2) `elementType="INTERNAL"` → `INCLUDED` (v1.6.1 이전 4-way 흡수)
 *            (3) `elementType="MEASURE"` (SMQ 시대) → `INCLUDED`
 *            (4) `elementType="DIMENSION"` (SMQ 시대) → `INCLUDED`
 *            (5) `isExcluded=true` legacy boolean → `EXCLUDED` *강제* (elementType 무시) —
 *                두 신호 충돌 시 isExcluded 가 win, 사용자가 명시적으로 제외한 의도를 보존
 *            (6) join `expr` 만 있는 v1.6.0+ 포맷 그대로 통과, expr 없이 from/to 모델·left/right 컬럼 4-tuple 만 있는
 *                옛 포맷은 하나의 expr 로 합성
 *            (7) 가시성 축의 옛 키 `elementType` 은 현 키 `visibility` 가 없을 때 읽힌다 —
 *                v2.13.0 이전 export 는 전부 옛 키로 적혀 있다
 *            (8) 은퇴한 Analytic Layer 의 `analysisContexts` 키가 든 옛 export 도 실패하지 않는다 — 그 키는
 *                읽지 않고 "더 이상 가져오지 않는다" 경고만 남기며, 나머지는 그대로 반영된다
 *            (9) Model·Element 시절의 키 `models[].elements[]` 는 맨 위에 `tables` 가 없을 때 읽힌다 — 그 파일의
 *                `columns` 는 물리 컬럼의 참고 목록이라 Semantic Column 으로 읽지 않는다
 *          같은 파일 안의 같은 name 은 첫 항목만 반영하고 나머지는 경고로 건너뛴다 — import 전체가 실패하지 않는다.
 *          가져오기 양식은 export 와 같은 키로 적힌다.
 *          매핑 변경 시 운영자가 보관 중인 export 파일이 더 이상 import 안 됨 — schema evolution
 *          부담을 사용자에게 전가하지 않는 정책의 직접 잠금.
 *          Intent / 매핑 표는 `SlExportImportService.parseVisibility` 메서드 javadoc 에 정착.
 *
 * Rule: ACC-C11, SL-C7, TI-I61
 */
@DisplayName("SL Import legacy 호환 — backward read compatibility")
class SlExportImportLegacyTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private SemanticJoinRepository joinRepository;
    @Autowired private AgentCustomContextRepository agentCustomContextRepository;
    @Autowired private SemanticExpressionRepository expressionRepository;

    private static final Integer DB_CONN_ID = 1;

    // ===== ColumnVisibility legacy → INCLUDED =====

    @Test
    @DisplayName("legacy VISIBLE visibility → INCLUDED으로 import")
    void importLegacy_visibleElementType_convertedToIncluded() {
        LayerVersion version = createBranchWithColumn(
                "Orders", "t_orders", "amount", "amount", ColumnVisibility.EXCLUDED);

        Map<String, Object> payload = singleColumnPayload(
                "Orders", "t_orders", "amount", "amount", "VISIBLE", "string");

        exportImportService.mergeImport(version.getVersionId(), payload, ExportScope.ALL);

        SemanticColumn updated = findColumn(version.getVersionId(), "Orders", "amount");
        assertThat(updated.getVisibility()).isEqualTo(ColumnVisibility.INCLUDED);
    }

    @Test
    @DisplayName("legacy INTERNAL visibility → INCLUDED으로 import (v1.6.1 이전 4-way 흡수)")
    void importLegacy_internalElementType_convertedToIncluded() {
        LayerVersion version = createBranchWithColumn(
                "Orders", "t_orders", "amount", "amount", ColumnVisibility.EXCLUDED);

        Map<String, Object> payload = singleColumnPayload(
                "Orders", "t_orders", "amount", "amount", "INTERNAL", "number");

        exportImportService.mergeImport(version.getVersionId(), payload, ExportScope.ALL);

        SemanticColumn updated = findColumn(version.getVersionId(), "Orders", "amount");
        assertThat(updated.getVisibility()).isEqualTo(ColumnVisibility.INCLUDED);
    }

    @Test
    @DisplayName("SMQ 시대 MEASURE visibility → INCLUDED으로 import")
    void importLegacy_smqMeasure_convertedToIncluded() {
        LayerVersion version = createBranchWithColumn(
                "Orders", "t_orders", "amount", "amount", ColumnVisibility.EXCLUDED);

        Map<String, Object> payload = singleColumnPayload(
                "Orders", "t_orders", "amount", "amount", "MEASURE", "number");

        exportImportService.mergeImport(version.getVersionId(), payload, ExportScope.ALL);

        SemanticColumn updated = findColumn(version.getVersionId(), "Orders", "amount");
        assertThat(updated.getVisibility()).isEqualTo(ColumnVisibility.INCLUDED);
    }

    @Test
    @DisplayName("SMQ 시대 DIMENSION visibility → INCLUDED으로 import")
    void importLegacy_smqDimension_convertedToIncluded() {
        LayerVersion version = createBranchWithColumn(
                "Orders", "t_orders", "status", "status", ColumnVisibility.EXCLUDED);

        Map<String, Object> payload = singleColumnPayload(
                "Orders", "t_orders", "status", "status", "DIMENSION", "string");

        exportImportService.mergeImport(version.getVersionId(), payload, ExportScope.ALL);

        SemanticColumn updated = findColumn(version.getVersionId(), "Orders", "status");
        assertThat(updated.getVisibility()).isEqualTo(ColumnVisibility.INCLUDED);
    }

    @Test
    @DisplayName("isExcluded=true legacy boolean → EXCLUDED으로 강제 변환")
    void importLegacy_isExcludedBoolean_forcesExcluded() {
        LayerVersion version = createBranchWithColumn(
                "Orders", "t_orders", "internal_flag", "internal_flag", ColumnVisibility.INCLUDED);

        Map<String, Object> el = new LinkedHashMap<>();
        el.put("name", "internal_flag");
        el.put("column", "internal_flag");
        el.put("type", "string");
        el.put("elementType", "VISIBLE");   // legacy key + legacy value
        el.put("isExcluded", true);          // legacy boolean — wins over elementType

        Map<String, Object> payload = wrapTablePayload("Orders", "t_orders", List.of(el));
        exportImportService.mergeImport(version.getVersionId(), payload, ExportScope.ALL);

        SemanticColumn updated = findColumn(version.getVersionId(), "Orders", "internal_flag");
        assertThat(updated.getVisibility()).isEqualTo(ColumnVisibility.EXCLUDED);
    }

    @Test
    @DisplayName("옛 키 elementType 에 현 값이 실려 와도 읽힌다 (v2.13.0 이전 export)")
    void importLegacy_oldKeyElementType_isRead() {
        LayerVersion version = createBranchWithColumn(
                "Orders", "t_orders", "amount", "amount", ColumnVisibility.INCLUDED);

        Map<String, Object> el = new LinkedHashMap<>();
        el.put("name", "amount");
        el.put("column", "amount");
        el.put("type", "string");
        el.put("elementType", "EXCLUDED");

        Map<String, Object> payload = wrapTablePayload("Orders", "t_orders", List.of(el));
        exportImportService.mergeImport(version.getVersionId(), payload, ExportScope.ALL);

        SemanticColumn updated = findColumn(version.getVersionId(), "Orders", "amount");
        assertThat(updated.getVisibility()).isEqualTo(ColumnVisibility.EXCLUDED);
    }

    // ===== Join expr import =====

    @Test
    @DisplayName("expr 만 있는 join → 그대로 import")
    void importJoinExpr_passthrough() {
        // 카탈로그가 비면 join 이 legacy 형식이라서가 아니라 참조가 없어서 거부된다 — 이 테스트가
        // 보려는 것은 형식 호환이므로 참조 대상을 먼저 깐다.
        LayerVersion version = createBranchWithJoinTargets();

        Map<String, Object> join = new LinkedHashMap<>();
        join.put("expr", "LEFT JOIN Products ON Orders.product_id = Products.id");

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("joins", List.of(join));

        exportImportService.mergeImport(version.getVersionId(), payload, ExportScope.ALL);

        List<SemanticJoin> joins = joinRepository.findByVersionIdOrderByNameAsc(version.getVersionId());
        assertThat(joins).hasSize(1);
        assertThat(joins.get(0).getExpr()).isEqualTo("LEFT JOIN Products ON Orders.product_id = Products.id");
    }

    @Test
    @DisplayName("expr 없이 4-tuple 만 있는 옛 join → 하나의 expr 로 합성해 import")
    void importLegacy_joinFourTuple_synthesizedIntoExpr() {
        LayerVersion version = createBranchWithJoinTargets();

        Map<String, Object> join = new LinkedHashMap<>();
        join.put("fromModelName", "Orders");
        join.put("toModelName", "Products");
        join.put("leftColumn", "product_id");
        join.put("rightColumn", "id");

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("joins", List.of(join));

        exportImportService.mergeImport(version.getVersionId(), payload, ExportScope.ALL);

        List<SemanticJoin> joins = joinRepository.findByVersionIdOrderByNameAsc(version.getVersionId());
        assertThat(joins).hasSize(1);
        assertThat(joins.get(0).getExpr()).isEqualTo("Orders.product_id = Products.id");
    }

    @Test
    @DisplayName("4-tuple 컬럼이 목록인 옛 join → 빈 항목은 거르고 합성")
    void importLegacy_joinFourTupleColumnList_synthesizedIntoExpr() {
        LayerVersion version = createBranchWithJoinTargets();

        Map<String, Object> join = new LinkedHashMap<>();
        join.put("fromModelName", "Orders");
        join.put("toModelName", "Products");
        join.put("leftColumn", Arrays.asList("product_id", ""));
        join.put("rightColumn", Arrays.asList("id", null));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("joins", List.of(join));

        exportImportService.mergeImport(version.getVersionId(), payload, ExportScope.ALL);

        List<SemanticJoin> joins = joinRepository.findByVersionIdOrderByNameAsc(version.getVersionId());
        assertThat(joins).hasSize(1);
        assertThat(joins.get(0).getExpr()).isEqualTo("Orders.product_id = Products.id");
    }

    @Test
    @DisplayName("합성할 수 없는 join 은 경고하고 건너뛴다 — 조용히 사라지지 않는다")
    @SuppressWarnings("unchecked")
    void importLegacy_unreadableJoin_warns() {
        LayerVersion version = createBranchWithJoinTargets();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("joins", List.of(Map.of("name", "broken", "fromModelName", "Orders")));

        Map<String, Object> summary = exportImportService.mergeImport(version.getVersionId(), payload, ExportScope.ALL);

        assertThat((List<String>) summary.get("warnings")).anyMatch(w -> w.contains("broken"));
    }

    // ===== 은퇴한 Analytic Layer =====

    @Test
    @DisplayName("옛 export 의 analysisContexts 는 읽지 않고 경고만 남기며 나머지는 반영된다")
    void importLegacy_analysisContexts_skippedWithWarning() {
        LayerVersion version = createBranchWithJoinTargets();

        Map<String, Object> expression = new LinkedHashMap<>();
        expression.put("name", "상품수");
        expression.put("expr", "COUNT(Orders.product_id)");
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("expressions", List.of(expression));
        payload.put("analysisContexts", List.of(Map.of(
                "name", "c1",
                "measures", List.of(Map.of("refKind", "EXPRESSION", "refName", "상품수")))));

        Map<String, Object> summary = exportImportService.mergeImport(version.getVersionId(), payload, ExportScope.ALL);

        assertThat(expressionRepository.findByVersionIdOrderByExpressionIdAsc(version.getVersionId()))
                .extracting(SemanticExpression::getName).containsExactly("상품수");
        assertThat(summary).doesNotContainKey("analysisContexts");
        @SuppressWarnings("unchecked")
        List<String> warnings = (List<String>) summary.get("warnings");
        assertThat(warnings).anyMatch(w -> w.contains("Analysis Context") && w.contains("더 이상 가져오지 않는다"));
    }

    // ===== 같은 파일 안의 같은 name =====

    @Test
    @DisplayName("같은 name 의 expression 이 두 번 있으면 첫 항목만 반영하고 경고를 남긴다")
    void importDuplicateExpressionName_keepsFirstAndWarns() {
        LayerVersion version = createBranchWithJoinTargets();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("expressions", List.of(
                Map.of("name", "a", "expr", "COUNT(Orders.product_id)"),
                Map.of("name", "a", "expr", "COUNT(DISTINCT Orders.product_id)"),
                Map.of("name", "b", "expr", "MAX(Orders.product_id)")));

        Map<String, Object> summary = exportImportService.mergeImport(version.getVersionId(), payload, ExportScope.ALL);

        List<SemanticExpression> stored = expressionRepository.findByVersionIdOrderByExpressionIdAsc(version.getVersionId());
        assertThat(stored).extracting(SemanticExpression::getName, SemanticExpression::getExpr)
                .containsExactlyInAnyOrder(
                        tuple("a", "COUNT(Orders.product_id)"),
                        tuple("b", "MAX(Orders.product_id)"));
        assertThat((List<?>) summary.get("warnings")).anySatisfy(w -> assertThat((String) w).contains("'a'"));
    }

    @Test
    @DisplayName("같은 name 의 join 이 두 번 있으면 첫 항목만 반영하고 경고를 남긴다")
    void importDuplicateJoinName_keepsFirstAndWarns() {
        LayerVersion version = createBranchWithJoinTargets();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("joins", List.of(
                Map.of("name", "j", "expr", "LEFT JOIN Products ON Orders.product_id = Products.id"),
                Map.of("name", "j", "expr", "INNER JOIN Products ON Orders.product_id = Products.id")));

        Map<String, Object> summary = exportImportService.mergeImport(version.getVersionId(), payload, ExportScope.ALL);

        List<SemanticJoin> joins = joinRepository.findByVersionIdOrderByNameAsc(version.getVersionId());
        assertThat(joins).hasSize(1);
        assertThat(joins.get(0).getExpr()).isEqualTo("LEFT JOIN Products ON Orders.product_id = Products.id");
        assertThat((List<?>) summary.get("warnings")).anySatisfy(w -> assertThat((String) w).contains("'j'"));
    }

    // ===== 가져오기 양식 =====

    @Test
    @DisplayName("가져오기 양식은 SL export 와 같은 키로 적힌다")
    @SuppressWarnings("unchecked")
    void importTemplate_keysMatchSlExport() {
        LayerVersion version = createBranchWithJoinTargets();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("expressions", List.of(Map.of("name", "e", "expr", "COUNT(Orders.product_id)")));
        payload.put("joins", List.of(Map.of("name", "j", "expr", "LEFT JOIN Products ON Orders.product_id = Products.id")));
        exportImportService.mergeImport(version.getVersionId(), payload, ExportScope.ALL);

        Map<String, Object> exported = exportImportService.exportVersion(version.getVersionId(), ExportScope.SL);
        Map<String, Object> template = exportImportService.getImportTemplate();

        assertThat(template.keySet()).containsExactlyInAnyOrderElementsOf(exported.keySet());
        for (String block : List.of("tables", "expressions", "joins")) {
            assertThat(firstItem(template, block).keySet()).as(block)
                    .containsExactlyInAnyOrderElementsOf(firstItem(exported, block).keySet());
        }
        Map<String, Object> exportedTable = firstItem(exported, "tables");
        Map<String, Object> templateTable = firstItem(template, "tables");
        assertThat(firstItem(templateTable, "columns").keySet())
                .containsExactlyInAnyOrderElementsOf(firstItem(exportedTable, "columns").keySet());
    }

    /** 양식의 샘플 Eval Case 는 채점 설정을 비워 둔다 — 채워 올린 케이스가 전역 설정을 따라야 한다(구체 값을 미리 채우지 않는다). */
    @Test
    @DisplayName("가져오기 양식의 샘플 Eval Case 는 채점 설정이 비어 있다")
    @SuppressWarnings("unchecked")
    void importTemplate_sampleEvalCaseLeavesScoringSettingsUnset() {
        Map<String, Object> sample = firstItem(exportImportService.getImportTemplate(), "evalCases");

        assertThat(sample).containsKeys("ignoreRowOrder", "ignoreColumnOrder", "allowExtraColumn");
        assertThat(sample.get("ignoreRowOrder")).isNull();
        assertThat(sample.get("ignoreColumnOrder")).isNull();
        assertThat(sample.get("allowExtraColumn")).isNull();
    }

    /** 양식의 샘플 Code Mapping 은 Column Hint 를 샘플 semantic column 이 매핑한 DB column 이름으로 보인다 — 그대로 따라 쓴 mapping 이 inert 가 되지 않는다. */
    @Test
    @DisplayName("가져오기 양식의 샘플 Code Mapping Column Hint 는 샘플 semantic column 의 DB column 이름이다")
    void importTemplate_sampleCodeMappingColumnHintIsDbColumnName() {
        Map<String, Object> template = exportImportService.getImportTemplate();
        Map<String, Object> sampleColumn = firstItem(firstItem(template, "tables"), "columns");
        Map<String, Object> sampleMapping = firstItem(template, "codeMappings");

        assertThat(sampleMapping.get("columnHint")).isEqualTo(sampleColumn.get("column"));
    }

    // ===== Model·Element 시절의 키 =====

    @Test
    @DisplayName("옛 키 models[].elements[] 는 읽히고, 그 파일의 columns(물리 목록)는 Semantic Column 으로 읽지 않는다")
    void importLegacy_modelsAndElementsKeys_areRead() {
        LayerVersion version = createBranchWithColumn(
                "Orders", "t_orders", "amount", "amount", ColumnVisibility.INCLUDED);
        Map<String, Object> el = new LinkedHashMap<>();
        el.put("name", "amount");
        el.put("column", "amount");
        el.put("visibility", "EXCLUDED");
        Map<String, Object> payload = wrapTablePayload("Orders", "t_orders", List.of(el));
        Map<String, Object> model = firstItem(payload, "models");
        model.put("columns", List.of(Map.of("columnName", "amount", "dataType", "NUMBER")));

        exportImportService.mergeImport(version.getVersionId(), payload, ExportScope.ALL);

        assertThat(findColumn(version.getVersionId(), "Orders", "amount").getVisibility())
                .isEqualTo(ColumnVisibility.EXCLUDED);
    }

    @Test
    @DisplayName("지금 키 tables[].columns[] 가 읽힌다")
    void importCurrent_tablesAndColumnsKeys_areRead() {
        LayerVersion version = createBranchWithColumn(
                "Orders", "t_orders", "amount", "amount", ColumnVisibility.INCLUDED);
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("name", "amount");
        column.put("column", "amount");
        column.put("visibility", "EXCLUDED");
        Map<String, Object> table = new LinkedHashMap<>();
        table.put("name", "Orders");
        table.put("tableName", "t_orders");
        table.put("columns", List.of(column));
        table.put("physicalColumns", List.of(Map.of("columnName", "amount", "dataType", "NUMBER")));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tables", List.of(table));

        exportImportService.mergeImport(version.getVersionId(), payload, ExportScope.ALL);

        assertThat(findColumn(version.getVersionId(), "Orders", "amount").getVisibility())
                .isEqualTo(ColumnVisibility.EXCLUDED);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> firstItem(Map<String, Object> parent, String key) {
        List<Map<String, Object>> items = (List<Map<String, Object>>) parent.get(key);
        assertThat(items).as(key).isNotEmpty();
        return items.get(0);
    }

    // ===== custom context 블록의 키 개명 (v2.10.12) =====

    @Test
    @DisplayName("legacy `rules` 키로 export 된 파일도 custom context를 반영한다")
    void importLegacy_rulesKey_stillApplies() {
        assertKeyApplies("rules");
    }

    @Test
    @DisplayName("현재 키 `customContexts` 도 같은 것을 반영한다 — 폴백이 현재 형식을 가리지 않는다")
    void importCurrent_customContextsKey_applies() {
        assertKeyApplies("customContexts");
    }

    /** 같은 payload 를 키 이름만 달리해 넣고, 둘 다 대상 행에 닿는지 본다. */
    private void assertKeyApplies(String blockKey) {
        LayerVersion branch = createEmptyBranch();
        AgentCustomContext row = agentCustomContextRepository.saveAndFlush(AgentCustomContext.builder()
                .versionId(branch.getVersionId())
                .ownerType(AgentCustomContextOwnerType.UNIVERSE)
                .ownerKey(AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY)
                .kind(AgentCustomContextKind.MEMORY)
                .title("분석 절차")
                .status(AgentCustomContextStatus.ACTIVE)
                .priority(0)
                .build());

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put(blockKey, List.of(Map.of(
                "ownerKey", AgentCustomContextOwnerType.UNIVERSE_OWNER_KEY,
                "title", "분석 절차",
                "status", "DEACTIVE",
                "body", "가져온 본문")));

        exportImportService.mergeImport(branch.getVersionId(), payload, ExportScope.ALL);

        assertThat(agentCustomContextRepository.findById(row.getId()).orElseThrow().isActive())
                .as("%s 키가 읽히지 않으면 아무 일도 일어나지 않는다 — 실패가 침묵이라 이 단언이 유일한 신호다",
                        blockKey)
                .isFalse();
    }

    // ===== helpers =====

    private LayerVersion createEmptyBranch() {
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "init " + suffix);
        return versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "legacy-" + suffix, "legacy import test", "tester");
    }

    /** {@code LEFT JOIN Products ON Orders.product_id = Products.id} 가 가리키는 카탈로그. */
    private LayerVersion createBranchWithJoinTargets() {
        LayerVersion main = versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "init");
        tableWithColumn(main, "Orders", "t_orders", "product_id");
        tableWithColumn(main, "Products", "t_products", "id");

        String suffix = UUID.randomUUID().toString().substring(0, 6);
        return versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "legacy-" + suffix, "legacy import test", "tester");
    }

    private void tableWithColumn(LayerVersion version, String modelName, String tableName, String column) {
        SemanticTable m = tableRepository.save(SemanticTable.builder()
                .versionId(version.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name(modelName)
                .tableName(tableName)
                .build());
        columnRepository.save(SemanticColumn.builder()
                .versionId(m.getVersionId())
               .tableId(m.getTableId())
                .name(column)
                .column(column)
                .type("string")
                .visibility(ColumnVisibility.INCLUDED)
                .build());
    }

    private LayerVersion createBranchWithColumn(String modelName, String tableName,
                                                  String semanticColumnName, String column,
                                                  ColumnVisibility initialType) {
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
                .name(semanticColumnName)
                .column(column)
                .type("string")
                .visibility(initialType)
                .build());

        String suffix = UUID.randomUUID().toString().substring(0, 6);
        return versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "legacy-" + suffix, "legacy import test", "tester");
    }

    private Map<String, Object> singleColumnPayload(String modelName, String tableName,
                                                     String semanticColumnName, String column,
                                                     String visibility, String type) {
        Map<String, Object> el = new LinkedHashMap<>();
        el.put("name", semanticColumnName);
        el.put("column", column);
        el.put("type", type);
        el.put("elementType", visibility);   // legacy export 는 옛 키로 적혀 있다
        return wrapTablePayload(modelName, tableName, List.of(el));
    }

    private Map<String, Object> wrapTablePayload(String modelName, String tableName,
                                                  List<Map<String, Object>> elements) {
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("name", modelName);
        model.put("tableName", tableName);
        model.put("elements", elements);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("models", List.of(model));
        return payload;
    }

    private SemanticColumn findColumn(Long versionId, String modelName, String column) {
        Optional<SemanticTable> m = tableRepository.findByVersionIdAndName(versionId, modelName);
        assertThat(m).isPresent();
        List<SemanticColumn> els = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(m.get().getVersionId(), m.get().getTableId());
        return els.stream()
                .filter(e -> column.equalsIgnoreCase(e.getColumn()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("element not found: " + column));
    }
}
