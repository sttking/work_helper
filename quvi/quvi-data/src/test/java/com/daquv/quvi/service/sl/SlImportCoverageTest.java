package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.SlExprSourceResolver;
import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.daquv.quvi.fixture.JsonMaps.mapAt;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import com.daquv.quvi.fixture.TestDatabases;
import org.springframework.test.context.TestPropertySource;

/**
 * Purpose: invariant — payload 는 자기가 덮는다고 밝힌 범위 안에서만 전체 상태 선언으로 읽힌다.
 *          밝힌 소스 집합이 대상 Universe 의 소스 전부면 전체 선언, 부분집합이면 부분 선언이고,
 *          부분 선언에서 "payload 에 없으면 처분" 은 덮은 소스 안에서만 일어난다. 소스를 유도할 수
 *          없는 것(Code Mapping, 참조 semantic table 이 없는 expression)은 부분 선언에서 손대지 않고 그 이름을
 *          알린다 — 덮은 범위 밖이라 남긴 것은 알리지 않는다. 좌표를 안 밝힌 옛 파일은
 *          대상이 소스 하나뿐일 때만 전체 선언이고, 소스가 여럿이면 아무것도 처분하지도 알리지도 않는다.
 *          model 은 payload 가 말한 소스 안에서만 붙는다 — 이름은 version 안에서 유일해 소스를 안 보면
 *          다른 소스의 동명 model 에 정확히 맞는다. element 강등도 처분이다 — 범위 밖 소스의 model 에 이름으로
 *          붙었으면(옛 파일, 또는 sourceRef 가 덮은 소스로 풀리지 않은 model) payload 에 없는 컬럼을 내리지 않는다.
 *
 *          <p>expr 이 어느 소스에 사는지를 <i>유도</i>하는 규칙은 {@link SlExprSourceResolver} 자기
 *          계약이라 여기서는 stub 한다 — 이 테스트가 잠그는 것은 그 값을 받아 <b>처분 범위</b>를
 *          가르는 판정이다.
 *
 * Rule: SL-C7, SL-IIMP2, SL-IIMP5, SL-IIMP6
 */
@DisplayName("SL JSON import — 덮개 선언과 처분 범위")
@TestPropertySource(properties = TestDatabases.OWN + "sl-import-coverage" + TestDatabases.OPTIONS)
class SlImportCoverageTest extends BaseSlIntegrationTest {

    private static final Long CONN_A = 5010L;
    private static final Long CONN_B = 5020L;

    @Autowired private SlVersionService versionService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticExpressionRepository expressionRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UniverseSourceRepository universeSourceRepository;
    @Autowired private CodeMappingRepository codeMappingRepository;
    @Autowired private ColumnDescriptionHelper columnDescriptionHelper;

    @MockBean private SlExprSourceResolver exprSourceResolver;

    private Long universeId;
    private Long bindingA;
    private Long bindingB;

    @BeforeEach
    void twoSourceUniverse() {
        universeId = universeRepository.save(Universe.builder().name("coverage-universe").build()).getUniverseId();
        bindingA = bind(CONN_A);
        bindingB = bind(CONN_B);
    }

    @Test
    @DisplayName("부분 선언: 덮지 않은 소스의 expression 은 말 없이 남긴다")
    void partialDeclaration_keepsOtherSourceExpressions() {
        LayerVersion branch = branchWithBothSources();
        SemanticExpression kept = expression(branch, "count(t_tickets.id)");
        givenExprSource("count(t_tickets.id)", bindingB);

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payloadCovering(List.of(CONN_A), Map.of("expressions", List.of())), ExportScope.SL);

        assertThat(expressionRepository.findById(new SemanticExpression.PK(kept.getExpressionId(), kept.getVersionId()))).isPresent();
        assertThat(count(summary, "expressions", "deleted")).isZero();
        assertThat(warnings(summary)).isEmpty();
    }

    @Test
    @DisplayName("부분 선언: 소스를 유도할 수 없는 expression 은 남기고 그 이름을 알린다")
    void partialDeclaration_namesKeptExpressionWithoutSource() {
        LayerVersion branch = branchWithBothSources();
        SemanticExpression kept = expression(branch, "count(*)");
        givenExprSource("count(*)", null);

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payloadCovering(List.of(CONN_A), Map.of("expressions", List.of())), ExportScope.SL);

        assertThat(expressionRepository.findById(new SemanticExpression.PK(kept.getExpressionId(), kept.getVersionId()))).isPresent();
        assertThat(warnings(summary)).anyMatch(w -> w.contains("Expression " + kept.getName()));
    }

    @Test
    @DisplayName("부분 선언: payload 에 없는 Code Mapping 은 남기고 그 Column Hint 를 알린다")
    void partialDeclaration_namesKeptCodeMappings() {
        LayerVersion branch = branchWithBothSources();
        codeMapping(branch, "bank_cd");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payloadCovering(List.of(CONN_A), Map.of("codeMappings", List.of())), ExportScope.SL);

        assertThat(codeMappingRepository.findByVersionIdAndColumnHint(branch.getVersionId(), "bank_cd")).isPresent();
        assertThat(warnings(summary)).anyMatch(w -> w.contains("Code Mapping bank_cd"));
    }

    @Test
    @DisplayName("좌표를 안 밝힌 옛 파일은 소스가 여럿인 대상에서 payload 에 없는 Code Mapping 을 말 없이 남긴다")
    void legacyPayload_keepsCodeMappingsSilentlyWhenTargetHasManySources() {
        LayerVersion branch = branchWithBothSources();
        codeMapping(branch, "bank_cd");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                new LinkedHashMap<>(Map.of("codeMappings", List.of())), ExportScope.SL);

        assertThat(codeMappingRepository.findByVersionIdAndColumnHint(branch.getVersionId(), "bank_cd")).isPresent();
        assertThat(warnings(summary)).isEmpty();
    }

    @Test
    @DisplayName("전체 선언: 소스를 전부 덮으면 payload 에 없는 expression 을 지운다")
    void fullDeclaration_deletesAbsentExpressions() {
        LayerVersion branch = branchWithBothSources();
        SemanticExpression doomed = expression(branch, "count(t_tickets.id)");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payloadCovering(List.of(CONN_A, CONN_B), Map.of("expressions", List.of())), ExportScope.SL);

        assertThat(expressionRepository.findById(new SemanticExpression.PK(doomed.getExpressionId(), doomed.getVersionId()))).isEmpty();
        assertThat(count(summary, "expressions", "deleted")).isEqualTo(1);
    }

    @Test
    @DisplayName("이름이 맞아도 다른 소스의 model 에는 붙지 않는다")
    void tableName_doesNotCrossSources() {
        LayerVersion branch = branchWithBothSources();
        SemanticTable onSourceA = model(branch, bindingA, "orders", "t_orders");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payloadCovering(List.of(CONN_B), Map.of("tables", List.of(tableJson("orders", "t_orders")))),
                ExportScope.SL);

        assertThat(tableRepository.findById(new SemanticTable.PK(onSourceA.getTableId(), onSourceA.getVersionId())).orElseThrow().getDescription()).isNull();
        assertThat(count(summary, "tables", "skipped")).isEqualTo(1);
        assertThat(warnings(summary)).anyMatch(w -> w.contains("다른 소스의 Semantic Table"));
    }

    @Test
    @DisplayName("name 키가 없는 model 은 payload 가 말한 소스 안에서 tableName 으로 붙고, 다른 소스의 같은 tableName 은 건드리지 않는다")
    void tableWithoutNameKey_matchesByTableNameWithinItsSource() {
        LayerVersion branch = branchWithBothSources();
        SemanticColumn onA = element(model(branch, bindingA, "orders", "t_orders"), "id");
        SemanticColumn onB = element(model(branch, bindingB, "orders_b", "t_orders"), "id");
        Map<String, Object> nameless = tableJson("orders_b", "t_orders");
        nameless.remove("name");
        nameless.put("columns", List.of(Map.of("name", "id", "column", "id", "visibility", "EXCLUDED")));

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payloadCovering(List.of(CONN_B), Map.of("tables", List.of(nameless))), ExportScope.SL);

        assertThat(visibilityOf(onB)).isEqualTo(ColumnVisibility.EXCLUDED);
        assertThat(visibilityOf(onA)).isEqualTo(ColumnVisibility.INCLUDED);
        assertThat(tableRepository.findByVersionIdAndName(branch.getVersionId(), "orders_b")).isPresent();
        assertThat(count(summary, "tables", "updated")).isEqualTo(1);
    }

    @Test
    @DisplayName("좌표를 안 밝힌 옛 파일은 소스가 여럿인 대상에서 아무것도 처분하지 않는다")
    void legacyPayload_disposesNothingWhenTargetHasManySources() {
        LayerVersion branch = branchWithBothSources();
        SemanticExpression kept = expression(branch, "count(t_tickets.id)");
        givenExprSource("count(t_tickets.id)", bindingB);

        SemanticExpression unsourced = expression(branch, "count(*)");
        givenExprSource("count(*)", null);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("expressions", List.of());

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(), payload, ExportScope.SL);

        assertThat(expressionRepository.findById(new SemanticExpression.PK(kept.getExpressionId(), kept.getVersionId()))).isPresent();
        assertThat(expressionRepository.findById(new SemanticExpression.PK(unsourced.getExpressionId(), unsourced.getVersionId()))).isPresent();
        // 아무 소스도 덮지 않은 파일이라 남긴 것은 그 파일이 말하지 않은 것이다 — 알릴 것이 없다.
        assertThat(warnings(summary)).isEmpty();
    }

    @Test
    @DisplayName("좌표를 안 밝힌 옛 파일은 소스가 여럿인 대상에서 payload 에 없는 컬럼을 EXCLUDED 로 내리지 않는다")
    void legacyPayload_doesNotDemoteAbsentColumnsWhenTargetHasManySources() {
        LayerVersion branch = branchWithBothSources();
        SemanticTable onB = model(branch, bindingB, "orders", "t_orders");
        element(onB, "id");
        SemanticColumn amount = element(onB, "amount");
        Map<String, Object> legacyTable = tableJson("orders", "t_orders");
        legacyTable.remove(SlPayloadSourceResolver.SOURCE_REF_KEY);
        legacyTable.put("columns", List.of(Map.of("name", "id", "column", "id")));

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                new LinkedHashMap<>(Map.of("tables", List.of(legacyTable))), ExportScope.SL);

        assertThat(visibilityOf(amount)).isEqualTo(ColumnVisibility.INCLUDED);
        assertThat(count(summary, "columns", "excluded")).isZero();
    }

    @Test
    @DisplayName("부분 선언: sourceRef 가 덮은 소스로 풀리지 않아 이름으로 붙은 다른 소스의 model 은 컬럼을 내리지 않는다")
    void partialDeclaration_doesNotDemoteColumnsOfATableOutsideTheCoverage() {
        LayerVersion branch = branchWithBothSources();
        SemanticTable onB = model(branch, bindingB, "orders", "t_orders");
        element(onB, "id");
        SemanticColumn amount = element(onB, "amount");
        Map<String, Object> strayTable = tableJson("orders", "t_orders");
        strayTable.put(SlPayloadSourceResolver.SOURCE_REF_KEY, "s9");
        strayTable.put("columns", List.of(Map.of("name", "id", "column", "id")));

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payloadCovering(List.of(CONN_A), Map.of("tables", List.of(strayTable))), ExportScope.SL);

        assertThat(visibilityOf(amount)).isEqualTo(ColumnVisibility.INCLUDED);
        assertThat(count(summary, "columns", "excluded")).isZero();
    }

    @Test
    @DisplayName("부분 선언: 덮은 소스의 semantic column 은 description 을 비우면 지우고, 덮지 않은 소스의 것은 남긴다")
    void partialDeclaration_clearsEmptyDescriptionsOnlyWithinTheCoverage() {
        LayerVersion branch = branchWithBothSources();
        SemanticColumn covered = element(model(branch, bindingA, "orders", "t_orders"), "id");
        SemanticColumn outside = element(model(branch, bindingB, "tickets", "t_tickets"), "id");
        columnDescriptionHelper.write(branch.getVersionId(), covered.getColumnId(), "covered desc");
        columnDescriptionHelper.write(branch.getVersionId(), outside.getColumnId(), "outside desc");
        Map<String, Object> coveredTable = tableJson("orders", "t_orders");
        coveredTable.put("columns", List.of(Map.of("name", "id", "column", "id")));
        // 덮지 않은 소스의 semantic table 이 sourceRef 가 안 풀려 이름으로 붙은 경우
        Map<String, Object> strayTable = tableJson("tickets", "t_tickets");
        strayTable.put(SlPayloadSourceResolver.SOURCE_REF_KEY, "s9");
        strayTable.put("columns", List.of(Map.of("name", "id", "column", "id")));

        exportImportService.mergeImport(branch.getVersionId(),
                payloadCovering(List.of(CONN_A), Map.of("tables", List.of(coveredTable, strayTable))), ExportScope.SL);

        assertThat(columnDescriptionHelper.read(branch.getVersionId(), covered.getColumnId())).isNullOrEmpty();
        assertThat(columnDescriptionHelper.read(branch.getVersionId(), outside.getColumnId())).isEqualTo("outside desc");
    }

    @Test
    @DisplayName("부분 선언: 덮은 소스의 semantic table 은 description 이 빠지면 지우고, 덮지 않은 소스의 것은 남긴다")
    void partialDeclaration_clearsAbsentTableDescriptionsOnlyWithinTheCoverage() {
        LayerVersion branch = branchWithBothSources();
        SemanticTable covered = describedModel(branch, bindingA, "orders", "t_orders", "covered desc");
        SemanticTable outside = describedModel(branch, bindingB, "tickets", "t_tickets", "outside desc");
        // 덮지 않은 소스의 semantic table 이 sourceRef 가 안 풀려 이름으로 붙은 경우
        Map<String, Object> strayTable = tableJson("tickets", "t_tickets");
        strayTable.put(SlPayloadSourceResolver.SOURCE_REF_KEY, "s9");

        exportImportService.mergeImport(branch.getVersionId(),
                payloadCovering(List.of(CONN_A), Map.of("tables", List.of(tableJson("orders", "t_orders"), strayTable))),
                ExportScope.SL);

        assertThat(descriptionOf(covered)).isNull();
        assertThat(descriptionOf(outside)).isEqualTo("outside desc");
    }

    @Test
    @DisplayName("부분 선언: payload 에 없는 semantic table 은 덮은 소스의 것만 알리고, 덮지 않은 소스의 것은 말 없이 남긴다")
    void partialDeclaration_warnsAboutAbsentTablesOnlyWithinTheCoverage() {
        LayerVersion branch = branchWithBothSources();
        model(branch, bindingA, "orders", "t_orders");
        model(branch, bindingB, "tickets", "t_tickets");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payloadCovering(List.of(CONN_A), Map.of("tables", List.of())), ExportScope.SL);

        assertThat(warnings(summary)).anyMatch(w -> w.contains("Semantic Table 'orders'"));
        assertThat(warnings(summary)).noneMatch(w -> w.contains("tickets"));
    }

    @Test
    @DisplayName("좌표를 안 밝힌 옛 파일은 소스가 여럿인 대상에서 payload 에 없는 semantic table 을 알리지 않는다")
    void legacyPayload_doesNotWarnAboutAbsentTablesWhenTargetHasManySources() {
        LayerVersion branch = branchWithBothSources();
        model(branch, bindingA, "orders", "t_orders");
        model(branch, bindingB, "tickets", "t_tickets");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                new LinkedHashMap<>(Map.of("tables", List.of())), ExportScope.SL);

        assertThat(warnings(summary)).isEmpty();
    }

    // ===== Helpers =====

    private void codeMapping(LayerVersion version, String columnHint) {
        codeMappingRepository.save(CodeMapping.builder()
                .universeId(universeId)
                .versionId(version.getVersionId())
                .columnHint(columnHint)
                .build());
    }

    private SemanticColumn element(SemanticTable model, String column) {
        return columnRepository.save(SemanticColumn.builder()
                .versionId(model.getVersionId())
                .tableId(model.getTableId())
                .name(column)
                .column(column)
                .type("NUMBER")
                .visibility(ColumnVisibility.INCLUDED)
                .build());
    }

    private ColumnVisibility visibilityOf(SemanticColumn element) {
        return columnRepository.findById(new SemanticColumn.PK(element.getColumnId(), element.getVersionId()))
                .orElseThrow().getVisibility();
    }

    private Long bind(Long dbConnectionId) {
        return universeSourceRepository.save(UniverseSource.builder()
                .universeId(universeId)
                .sourceKind(UniverseSourceKind.DB)
                .sourceId(dbConnectionId)
                .build()).getUniverseSourceId();
    }

    private LayerVersion branchWithBothSources() {
        versionService.createVersionForUniverse(universeId, "initial main");
        return versionService.createBranchForUniverse(universeId, "coverage-test", "import", "tester");
    }

    private SemanticTable model(LayerVersion version, Long binding, String name, String tableName) {
        return tableRepository.save(SemanticTable.builder()
                .versionId(version.getVersionId())
                .universeSourceId(binding)
                .name(name)
                .tableName(tableName)
                .build());
    }

    private SemanticTable describedModel(LayerVersion version, Long binding, String name, String tableName,
                                         String description) {
        return tableRepository.save(SemanticTable.builder()
                .versionId(version.getVersionId())
                .universeSourceId(binding)
                .name(name)
                .tableName(tableName)
                .description(description)
                .build());
    }

    private String descriptionOf(SemanticTable table) {
        return tableRepository.findById(new SemanticTable.PK(table.getTableId(), table.getVersionId()))
                .orElseThrow().getDescription();
    }

    private SemanticExpression expression(LayerVersion version, String expr) {
        return expressionRepository.save(SemanticExpression.builder().name("expression_" + System.nanoTime())
                .versionId(version.getVersionId()).expr(expr).build());
    }

    private void givenExprSource(String expr, Long binding) {
        lenient().when(exprSourceResolver.sourceOfExpression(any(), eq(expr), any())).thenReturn(binding);
    }

    /** 그 연결들을 덮는다고 선언한 payload — 좌표 대신 운영자 짝짓기로 지목한다. */
    private Map<String, Object> payloadCovering(List<Long> connectionIds, Map<String, Object> blocks) {
        List<Map<String, Object>> sources = new java.util.ArrayList<>();
        Map<String, Object> mapping = new LinkedHashMap<>();
        for (int i = 0; i < connectionIds.size(); i++) {
            String ref = "s" + (i + 1);
            sources.add(Map.of("ref", ref, "dbType", "POSTGRESQL", "host", "unknown-host"));
            mapping.put(ref, connectionIds.get(i));
        }
        Map<String, Object> payload = new LinkedHashMap<>(blocks);
        payload.put(SlPayloadSourceResolver.SOURCES_KEY, sources);
        payload.put(SlPayloadSourceResolver.SOURCE_MAPPING_KEY, mapping);
        return payload;
    }

    private Map<String, Object> tableJson(String name, String tableName) {
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("name", name);
        model.put("tableName", tableName);
        model.put(SlPayloadSourceResolver.SOURCE_REF_KEY, "s1");
        return model;
    }

    private int count(Map<String, Object> summary, String section, String field) {
        return ((Number) mapAt(summary, section).get(field)).intValue();
    }

    @SuppressWarnings("unchecked")
    private List<String> warnings(Map<String, Object> summary) {
        Object w = summary.get("warnings");
        return w == null ? List.of() : (List<String>) w;
    }
}
