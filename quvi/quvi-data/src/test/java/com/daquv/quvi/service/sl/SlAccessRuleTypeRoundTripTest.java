package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.AccessRuleEnforcement;
import com.daquv.quvi.entity.AccessRuleType;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.SemanticAccessRule;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: invariant — export/import 왕복에서 규칙의 <b>자리</b>가 바뀌지 않는다. 자리가 바뀐 규칙은
 * 사라지지 않고 다른 규칙이 되며, 셰이핑은 그것을 성공으로 처리한다.
 *
 * <p>열람 컬럼 목록이 술어 자리로 강등되면 {@code WHERE ({{cols}})} 가 주입되고 결과는
 * {@code applied=true} 다 — 화면에도 "적용됨" 으로 보인다. 조용히 틀린 SQL 이 실행될 때까지 아무도
 * 모른다. 그래서 모르는 rule type 은 <b>가장 가까운 값으로 복원하지 않고 멈춘다</b>. 들이는 규칙은 화면 저장과 같은
 * 등록 거부를 지난다 — 거부되면 들이지 않고 기존 규칙을 둔다.
 *
 * <p>이전 라인 export 의 {@code rls} 단일 객체 {@code {whereCondition, viewParams}} 는 WHERE·RELATION 규칙으로
 * 옮겨진다 — 조각은 파싱하지 않고 그대로, enforcement 는 MANDATORY. 규칙을 하나도 읽지 못한 {@code rls} 는
 * 조용히 버리지 않고 경고한다(들어온 권한 설정이 사라진 채 성공으로 보이는 것이 가장 비싼 실패다).
 *
 * Rule: AS-I21
 */
@DisplayName("Access Rule type 의 export 왕복")
class SlAccessRuleTypeRoundTripTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticAccessRuleRepository accessRuleRepository;
    @Autowired private DbSourceRepository dbConnectionRepository;

    private Integer connectionId;
    private static final String TABLE = "Assets";

    @Test
    @DisplayName("column 규칙은 export 에 그 자리 그대로 실린다")
    void exportCarriesTheColumnRuleType() {
        LayerVersion branch = branchWithTable();
        saveRule(branch, AccessRuleType.COLUMN, "{{visible_asset_columns}}");

        Map<String, Object> exported = exportImportService.exportVersion(
                branch.getVersionId(), ExportScope.ALL);

        assertThat(ruleTypesOf(exported)).containsExactly("COLUMN");
    }

    @Test
    @DisplayName("column 규칙을 든 payload 는 column 으로 복원된다 — WHERE 로 강등되지 않는다")
    void columnRuleImportsAsColumn() {
        LayerVersion branch = branchWithTable();

        exportImportService.mergeImport(branch.getVersionId(),
                payloadWithRule("COLUMN", "MANDATORY"), ExportScope.ALL);

        SemanticAccessRule restored = onlyRuleOf(branch);
        assertThat(restored.getRuleType()).isEqualTo(AccessRuleType.COLUMN);
        assertThat(restored.getExpression()).isEqualTo("{{cols}}");
    }

    @Test
    @DisplayName("column 규칙은 best_effort 로 실려 와도 mandatory 로 복원된다")
    void columnRuleIsRestoredAsMandatory() {
        LayerVersion branch = branchWithTable();

        exportImportService.mergeImport(branch.getVersionId(),
                payloadWithRule("COLUMN", "BEST_EFFORT"), ExportScope.ALL);

        assertThat(onlyRuleOf(branch).getEnforcement()).isEqualTo(AccessRuleEnforcement.MANDATORY);
    }

    @Test
    @DisplayName("enforcement 는 화면 저장과 같은 표기를 읽는다 — best-effort 도 best_effort 이고, 모르는 값은 mandatory")
    void enforcementReadsTheSameSpellingsAsTheScreenSave() {
        LayerVersion branch = branchWithTable();
        exportImportService.mergeImport(branch.getVersionId(),
                payloadWithRule("WHERE", "best-effort"), ExportScope.ALL);
        assertThat(onlyRuleOf(branch).getEnforcement()).isEqualTo(AccessRuleEnforcement.BEST_EFFORT);

        LayerVersion other = branchWithTable();
        exportImportService.mergeImport(other.getVersionId(),
                payloadWithRule("WHERE", "optional"), ExportScope.ALL);
        assertThat(onlyRuleOf(other).getEnforcement()).isEqualTo(AccessRuleEnforcement.MANDATORY);
    }

    @Test
    @DisplayName("모르는 rule type 은 WHERE 로 떨어뜨리지 않고 가져오기를 멈춘다")
    void unknownRuleTypeStopsTheImport() {
        LayerVersion branch = branchWithTable();
        Map<String, Object> payload = payloadWithRule("MASK", "MANDATORY");

        assertThatThrownBy(() ->
                exportImportService.mergeImport(branch.getVersionId(), payload, ExportScope.ALL))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("MASK");
    }

    @Test
    @DisplayName("규칙 목록이 옛 키 rls 로 실린 export 도 읽는다 — 고객이 보관한 파일이 그 이름을 갖고 있다")
    void legacyRlsKeyStillImports() {
        LayerVersion branch = branchWithTable();
        Map<String, Object> payload = payloadWithRule("COLUMN", "MANDATORY");
        @SuppressWarnings("unchecked")
        Map<String, Object> model = ((List<Map<String, Object>>) payload.get("tables")).get(0);
        model.put(AccessRuleType.LEGACY_MANIFEST_KEY, model.remove(AccessRuleType.MANIFEST_KEY));

        exportImportService.mergeImport(branch.getVersionId(), payload, ExportScope.ALL);

        assertThat(onlyRuleOf(branch).getRuleType()).isEqualTo(AccessRuleType.COLUMN);
    }

    @Test
    @DisplayName("옛 rls 단일 객체 {whereCondition, viewParams} 는 WHERE·RELATION 규칙(MANDATORY)으로 옮겨지고 조각은 그대로다")
    void legacyRlsObjectBecomesMandatoryWhereAndRelationRules() {
        LayerVersion branch = branchWithTable();
        Map<String, Object> payload = payloadWithLegacyRls(Map.of(
                "whereCondition", "{{dept}} = 'D01'",
                "viewParams", "{{a}}, {{b}}"));

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(), payload, ExportScope.ALL);

        assertThat(rulesOf(branch))
                .as("경고: %s", summary.get("warnings"))
                .extracting(SemanticAccessRule::getRuleType, SemanticAccessRule::getEnforcement,
                        SemanticAccessRule::getExpression)
                .containsExactlyInAnyOrder(
                        tuple(AccessRuleType.WHERE, AccessRuleEnforcement.MANDATORY, "{{dept}} = 'D01'"),
                        tuple(AccessRuleType.RELATION, AccessRuleEnforcement.MANDATORY, "{{a}}, {{b}}"));
        assertThat(warningsOf(summary))
                .as("MANDATORY 로 옮겼다는 사실은 거부가 늘 수 있는 변화라 경고에 남는다")
                .anyMatch(w -> w.contains(TABLE) && w.contains("MANDATORY"));
    }

    @Test
    @DisplayName("옛 rls 객체에 whereCondition 만 있으면 WHERE 규칙 하나만 생긴다")
    void legacyRlsObjectWithOnlyWhereBecomesSingleWhereRule() {
        LayerVersion branch = branchWithTable();
        Map<String, Object> rls = new LinkedHashMap<>();
        rls.put("whereCondition", "{{dept}} = 'D01'");
        rls.put("viewParams", null);

        exportImportService.mergeImport(branch.getVersionId(), payloadWithLegacyRls(rls), ExportScope.ALL);

        assertThat(onlyRuleOf(branch).getRuleType()).isEqualTo(AccessRuleType.WHERE);
    }

    @Test
    @DisplayName("옛 rls 에서 규칙을 하나도 읽지 못하면 기존 규칙을 두고 경고한다 — 성공처럼 조용히 지나가지 않는다")
    void unreadableLegacyRlsWarnsAndKeepsTheExistingRule() {
        LayerVersion branch = branchWithTable();
        saveRule(branch, AccessRuleType.WHERE, "dept = {{dept}}");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payloadWithLegacyRls(Map.of("unknownField", "x")), ExportScope.ALL);

        assertThat(onlyRuleOf(branch).getExpression()).isEqualTo("dept = {{dept}}");
        assertThat(warningsOf(summary)).anyMatch(w -> w.contains(TABLE) && w.contains("rls"));
    }

    @Test
    @DisplayName("export 는 새 키로만 쓴다 — 옛 키 rls 를 다시 만들지 않는다")
    void exportWritesOnlyTheCurrentKey() {
        LayerVersion branch = branchWithTable();
        saveRule(branch, AccessRuleType.WHERE, "dept = {{dept}}");

        Map<String, Object> exported = exportImportService.exportVersion(
                branch.getVersionId(), ExportScope.ALL);

        @SuppressWarnings("unchecked")
        Map<String, Object> model = ((List<Map<String, Object>>) exported.get("tables")).get(0);
        assertThat(model).containsKey(AccessRuleType.MANIFEST_KEY)
                .doesNotContainKey(AccessRuleType.LEGACY_MANIFEST_KEY);
    }

    @Test
    @DisplayName("rule type 이 없는 옛 export 는 WHERE 로 읽는다 — 그때는 자리가 하나였다")
    void missingRuleTypeStillReadsAsWhere() {
        LayerVersion branch = branchWithTable();

        exportImportService.mergeImport(branch.getVersionId(),
                payloadWithRule(null, "MANDATORY"), ExportScope.ALL);

        assertThat(onlyRuleOf(branch).getRuleType()).isEqualTo(AccessRuleType.WHERE);
    }

    @Test
    @DisplayName("등록이 거부할 규칙(질의 별칭으로 한정한 술어)은 가져오지 않고, 기존 규칙을 그대로 둔 채 알린다")
    @SuppressWarnings("unchecked")
    void aRuleTheRegistrationRefusesIsNotImported_andTheExistingRuleStays() {
        LayerVersion branch = branchWithTable();
        saveRule(branch, AccessRuleType.COLUMN, "{{visible_asset_columns}}");
        Map<String, Object> payload = payloadWithRule("WHERE", "MANDATORY");
        Map<String, Object> model = ((List<Map<String, Object>>) payload.get("tables")).get(0);
        ((List<Map<String, Object>>) model.get("access_rules")).get(0).put("expression", "b.dept_no = 'D01'");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(), payload, ExportScope.ALL);

        assertThat(onlyRuleOf(branch).getExpression()).isEqualTo("{{visible_asset_columns}}");
        assertThat((List<String>) summary.get("warnings")).anyMatch(w -> w.contains("Access Rule 을 반영하지 않았다"));
    }

    // ===== helpers =====

    /** main 에 모델 하나를 세우고 branch 를 딴다 — 편집은 branch 에서만 된다. */
    private LayerVersion branchWithTable() {
        // 가져오기는 화면 저장과 같은 등록 거부를 지난다 — probe 가 돌 실제 DB Source 가 있어야 한다.
        connectionId = dbConnectionRepository.save(DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("localhost").port(5432).databaseName("assets").status("ACTIVE").build()).getId().intValue();
        LayerVersion main = versionService.createVersionForUniverse(
                universeIdFor(connectionId), "init");
        tableRepository.save(SemanticTable.builder()
                .versionId(main.getVersionId())
                .universeSourceId(universeSourceIdFor(connectionId))
                .name(TABLE)
                .tableName("assets")
                .build());
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        return versionService.createBranchForUniverse(
                universeIdFor(connectionId), "rls-" + suffix, "rls round trip", "tester");
    }

    private void saveRule(LayerVersion version, AccessRuleType type, String expression) {
        accessRuleRepository.save(SemanticAccessRule.builder()
                .tableId(modelOf(version).getTableId())
                .versionId(version.getVersionId())
                .ruleType(type)
                .enforcement(AccessRuleEnforcement.MANDATORY)
                .expression(expression)
                .build());
    }

    private Map<String, Object> payloadWithRule(String ruleType, String enforcement) {
        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("ruleType", ruleType);
        rule.put("enforcement", enforcement);
        rule.put("expression", "{{cols}}");

        Map<String, Object> model = new LinkedHashMap<>();
        model.put("name", TABLE);
        model.put("tableName", "assets");
        model.put("columns", List.of());
        model.put("access_rules", List.of(rule));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tables", List.of(model));
        return payload;
    }

    private Map<String, Object> payloadWithLegacyRls(Map<String, Object> rls) {
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("name", TABLE);
        model.put("tableName", "assets");
        model.put(AccessRuleType.LEGACY_MANIFEST_KEY, rls);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tables", List.of(model));
        return payload;
    }

    @SuppressWarnings("unchecked")
    private static List<String> warningsOf(Map<String, Object> summary) {
        return (List<String>) summary.getOrDefault("warnings", List.of());
    }

    private List<SemanticAccessRule> rulesOf(LayerVersion version) {
        return accessRuleRepository.findByVersionIdAndTableIdOrderByAccessRuleIdAsc(
                version.getVersionId(), modelOf(version).getTableId());
    }

    @SuppressWarnings("unchecked")
    private List<String> ruleTypesOf(Map<String, Object> exported) {
        List<Map<String, Object>> models = (List<Map<String, Object>>) exported.get("tables");
        return models.stream()
                .flatMap(m -> ((List<Map<String, Object>>) m.getOrDefault("access_rules", List.of())).stream())
                .map(r -> String.valueOf(r.get("ruleType")))
                .toList();
    }

    private SemanticTable modelOf(LayerVersion version) {
        return tableRepository.findByVersionIdAndName(version.getVersionId(), TABLE)
                .orElseThrow(() -> new AssertionError("model not found in version "
                        + version.getVersionId()));
    }

    private SemanticAccessRule onlyRuleOf(LayerVersion version) {
        List<SemanticAccessRule> rules = accessRuleRepository.findByVersionIdAndTableIdOrderByAccessRuleIdAsc(
                version.getVersionId(), modelOf(version).getTableId());
        assertThat(rules).hasSize(1);
        return rules.get(0);
    }
}
