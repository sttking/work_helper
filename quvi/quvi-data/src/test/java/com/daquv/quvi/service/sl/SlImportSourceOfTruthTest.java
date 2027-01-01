package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

import static com.daquv.quvi.fixture.JsonMaps.mapAt;

/**
 * Purpose: invariant — 두 정본 축 — 물리(대상 DB) vs 의미(JSON).
 *          SL 항목은 물리 실체가 있는 것(model/element 의 존재·type·column)과 없는 것(label·
 *          description·expression·join·context)으로 갈리고, 정본과 갱신 도구가 다르다.
 *          JSON import 는 의미 축만 소유한다:
 *            I-IMP1  물리 축 불가침 — payload 에만 있는 테이블/컬럼을 생성하지 않고, 대상 DB 에만
 *                    있는 컬럼도 대행 추가하지 않으며, 기존 element 의 컬럼 표기와 model 의
 *                    schema/db 도 덮어쓰지 않는다.
 *                    무시한 물리 축 주장은 조용히 넘기지 않고 warning 으로 알린다. 대상 DB 의 컬럼을
 *                    읽지 못해 type 대조를 못 한 것도 warning 으로 알린다.
 *            I-IMP2  의미 축 부재 = 비활성 의도 — element 는 EXCLUDED 강등, expression/join/
 *                    context 는 삭제, 빈 description 은 text_store 행 삭제.
 *                    model 은 존재가 물리 축이므로 지우지 않고 warning 만 — 그 element 는 강등한다.
 *                    codeMapping 은 이 payload 에 실리지 않는다 — version 축 밖이라 표면이
 *                    Code Mapping 화면으로 갈렸다.
 *            I-IMP2a 블록 키 부재 = 무진술 — 그 그룹 no-op.
 *            I-IMP3  상태 어휘 분리 — payload 의 visibility=DEPRECATED 는 무시하고, 이미 DEPRECATED 인
 *                    element 의 상태도 payload 로 바꾸지 않는다(import-from-db 전용).
 *
 * Rule: SL-I56, SL-IIMP1, SL-IIMP2, SL-IIMP2a, SL-IIMP3, SL-IIMP4
 */
@DisplayName("SL JSON import — 물리/의미 정본 축 분리")
class SlImportSourceOfTruthTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private SemanticExpressionRepository expressionRepository;
    @Autowired private SemanticJoinRepository joinRepository;
    @Autowired private ColumnDescriptionHelper columnDescriptionHelper;
    @Autowired private DbSourceRepository dbConnectionRepository;

    private static final Integer DB_CONN_ID = 1;

    // ===== 물리 축 불가침 =====

    @Test
    @DisplayName("I-IMP1: payload 에만 있는 model 은 생성하지 않고 skip + warning")
    void payloadOnlyTable_isNotCreated() {
        LayerVersion branch = branchWith("orders", "t_orders");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payload("tables", List.of(tableJson("products", "t_products", List.of()))),
                ExportScope.SL);

        assertThat(tableRepository.findByVersionIdAndName(branch.getVersionId(), "products")).isEmpty();
        assertThat(count(summary, "tables", "skipped")).isEqualTo(1);
        assertThat(warnings(summary)).anyMatch(w -> w.contains("products") && w.contains("DB에서 가져오기"));
    }

    @Test
    @DisplayName("I-IMP1: payload 에만 있는 컬럼은 element 를 생성하지 않고 skip + warning")
    void payloadOnlyColumn_isNotCreated() {
        LayerVersion branch = branchWith("orders", "t_orders");
        SemanticTable model = model(branch, "orders");
        element(model, "order_id", "order_id");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payload("tables", List.of(tableJson("orders", "t_orders", List.of(
                        columnJson("order_id", "order_id", null, null),
                        columnJson("shipped_at", "shipped_at", "출고시각", null))))),
                ExportScope.SL);

        assertThat(columnsOf(model)).containsExactly("order_id");
        assertThat(count(summary, "columns", "skipped")).isEqualTo(1);
        assertThat(warnings(summary)).anyMatch(w -> w.contains("shipped_at") && w.contains("DB에서 가져오기"));
    }

    @Test
    @DisplayName("I-IMP1: 기존 element 의 컬럼 표기를 payload 값으로 덮어쓰지 않고 warning")
    void payloadColumn_doesNotOverwriteStoredCasing() {
        LayerVersion branch = branchWith("orders", "t_orders");
        SemanticTable model = model(branch, "orders");
        SemanticColumn existing = element(model, "order_id", "order_id");

        // payload 가 같은 컬럼을 대문자로 주장한다. 매칭은 대소문자 무관이라 이 element 에 붙지만,
        // 표기는 물리 축이라 payload 가 주장할 수 없다 — 반영되는 것은 의미 축(label)뿐이다.
        Map<String, Object> upperCased = columnJson("order_id", "ORDER_ID", null, null);
        upperCased.put("label", "주문번호");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payload("tables", List.of(tableJson("orders", "t_orders", List.of(upperCased)))),
                ExportScope.SL);

        SemanticColumn reloaded = columnRepository.findById(new SemanticColumn.PK(existing.getColumnId(), existing.getVersionId())).orElseThrow();
        assertThat(reloaded.getColumn()).isEqualTo("order_id");
        assertThat(reloaded.getLabel()).isEqualTo("주문번호");
        assertThat(count(summary, "columns", "updated")).isEqualTo(1);
        // 조용히 무시하면 호출자는 표기가 반영된 줄 안다 — 무시 사실이 warning 에 남아야 한다
        assertThat(warnings(summary)).anyMatch(w -> w.contains("ORDER_ID") && w.contains("DB에서 가져오기"));
    }

    @Test
    @DisplayName("I-IMP1: payload 의 schemaName/dbName 은 반영하지 않고 warning")
    void payloadSchema_doesNotOverwriteStored() {
        LayerVersion branch = branchWith("orders", "t_orders");
        tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("orders")
                .tableName("t_orders")
                .schemaName("PROD_SCH")
                .build());

        // 다른 환경에서 뜬 export 가 그 환경의 스키마를 싣고 온다. 반영하면 여기 질의가 없는
        // 스키마로 나가거나(ORA-00942) 동명 테이블을 조용히 답한다.
        Map<String, Object> claim = tableJson("orders", "t_orders", List.of());
        claim.put("schemaName", "DEV_SCH");
        claim.put("dbName", "DEV_DB");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payload("tables", List.of(claim)), ExportScope.SL);

        SemanticTable reloaded = tableRepository
                .findByVersionIdAndName(branch.getVersionId(), "orders").orElseThrow();
        assertThat(reloaded.getSchemaName()).isEqualTo("PROD_SCH");
        assertThat(reloaded.getDbName()).isNull();
        assertThat(warnings(summary)).anyMatch(w -> w.contains("DEV_SCH") && w.contains("DB에서 가져오기"));
    }

    @Test
    @DisplayName("I-IMP1: 대상 DB 의 컬럼을 읽지 못하면 컬럼 존재·type 대조를 건너뛴 사실을 warning 으로 알린다")
    void introspectionFailure_isWarned() {
        // 직접 접속으로는 컬럼을 읽을 수 없는 dialect 라 조회가 그 자리에서 실패한다.
        Integer connectionId = dbConnectionRepository.save(DbSource.builder()
                .dbType(DbType.DATABRICKS).connectionType(ConnectionType.JDBC)
                .host("localhost").port(443).databaseName("orders").status("ACTIVE").build()).getId().intValue();
        versionService.createVersionForUniverse(universeIdFor(connectionId), "initial main");
        LayerVersion branch = versionService.createBranchForUniverse(
                universeIdFor(connectionId), "sot-test-introspect", "import", "tester");
        SemanticTable model = tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId())
                .universeSourceId(universeSourceIdFor(connectionId))
                .name("orders")
                .tableName("t_orders")
                .build());
        element(model, "order_id", "order_id");

        Map<String, Object> typed = columnJson("order_id", "order_id", null, null);
        typed.put("type", "INTEGER");
        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payload("tables", List.of(tableJson("orders", "t_orders", List.of(typed)))),
                ExportScope.SL);

        // 대조 없이 끝난 가져오기가 대조를 거친 가져오기와 같은 요약을 내면 아무도 모른다
        assertThat(warnings(summary)).anyMatch(w -> w.contains("'orders'") && w.contains("대조를 건너뛰었다"));
    }

    // ===== 의미 축 부재 = 비활성 의도 =====

    @Test
    @DisplayName("I-IMP2: payload 에 없는 element 는 삭제가 아니라 EXCLUDED 강등 (가역)")
    void columnAbsentFromPayload_isDemotedToExcluded() {
        LayerVersion branch = branchWith("orders", "t_orders");
        SemanticTable model = model(branch, "orders");
        element(model, "order_id", "order_id");
        SemanticColumn dropped = element(model, "legacy_flag", "legacy_flag");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payload("tables", List.of(tableJson("orders", "t_orders", List.of(
                        columnJson("order_id", "order_id", null, null))))),
                ExportScope.SL);

        // 행은 남는다 — 삭제는 물리 축 결정이므로 payload 가 주장할 수 없다
        SemanticColumn reloaded = columnRepository.findById(new SemanticColumn.PK(dropped.getColumnId(), dropped.getVersionId())).orElseThrow();
        assertThat(reloaded.getVisibility()).isEqualTo(ColumnVisibility.EXCLUDED);
        assertThat(count(summary, "columns", "excluded")).isEqualTo(1);
    }

    @Test
    @DisplayName("I-IMP2: column 은 있고 name 키가 없는 항목은 실린 것이다 — 강등하지 않고 이름을 유지한다")
    void columnWithoutNameKey_isCarriedAndKeepsName() {
        LayerVersion branch = branchWith("orders", "t_orders");
        SemanticTable model = model(branch, "orders");
        SemanticColumn kept = element(model, "order_id", "order_id");

        Map<String, Object> nameless = columnJson("order_id", "order_id", null, null);
        nameless.remove("name");
        nameless.put("label", "주문번호");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payload("tables", List.of(tableJson("orders", "t_orders", List.of(nameless)))),
                ExportScope.SL);

        SemanticColumn reloaded = columnRepository.findById(new SemanticColumn.PK(kept.getColumnId(), kept.getVersionId())).orElseThrow();
        assertThat(reloaded.getVisibility()).isEqualTo(ColumnVisibility.INCLUDED);
        assertThat(reloaded.getName()).isEqualTo("order_id");
        assertThat(reloaded.getLabel()).isEqualTo("주문번호");
        assertThat(count(summary, "columns", "excluded")).isZero();
        assertThat(count(summary, "columns", "updated")).isEqualTo(1);
    }

    @Test
    @DisplayName("I-IMP2: tableName 은 있고 name 키가 없는 model 은 실린 것이다 — 컬럼을 강등하지 않고 이름을 유지한다")
    void tableWithoutNameKey_isCarriedAndKeepsName() {
        LayerVersion branch = branchWith("orders", "t_orders");
        SemanticTable model = model(branch, "orders");
        SemanticColumn kept = element(model, "order_id", "order_id");

        Map<String, Object> column = columnJson("order_id", "order_id", null, null);
        column.put("label", "주문번호");
        Map<String, Object> nameless = tableJson("orders", "t_orders", List.of(column));
        nameless.remove("name");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payload("tables", List.of(nameless)), ExportScope.SL);

        SemanticColumn reloaded = columnRepository.findById(new SemanticColumn.PK(kept.getColumnId(), kept.getVersionId())).orElseThrow();
        assertThat(reloaded.getVisibility()).isEqualTo(ColumnVisibility.INCLUDED);
        assertThat(reloaded.getLabel()).isEqualTo("주문번호");
        assertThat(tableRepository.findByVersionIdAndName(branch.getVersionId(), "orders")).isPresent();
        assertThat(count(summary, "tables", "updated")).isEqualTo(1);
        assertThat(count(summary, "columns", "excluded")).isZero();
        assertThat(warnings(summary)).noneMatch(w -> w.contains("payload 에 없다"));
    }

    @Test
    @DisplayName("I-IMP2: name 도 tableName 도 없는 model 은 몇 번째 항목인지 밝혀 skip + warning")
    void tableNamingNothing_isSkippedWithWarning() {
        LayerVersion branch = branchWith("orders", "t_orders");
        SemanticTable model = model(branch, "orders");
        element(model, "order_id", "order_id");

        Map<String, Object> unnamed = tableJson("orders", "t_orders", List.of());
        unnamed.remove("name");
        unnamed.remove("tableName");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payload("tables", List.of(
                        tableJson("orders", "t_orders", List.of(columnJson("order_id", "order_id", null, null))),
                        unnamed)),
                ExportScope.SL);

        assertThat(count(summary, "tables", "updated")).isEqualTo(1);
        assertThat(count(summary, "tables", "skipped")).isEqualTo(1);
        assertThat(warnings(summary)).anyMatch(w -> w.contains("2번째 항목") && w.contains("tableName"));
    }

    @Test
    @DisplayName("I-IMP2: payload 가 비운 description 은 text_store 행까지 지운다 (옛 값 부활 방지)")
    void emptyDescription_clearsTextStore() {
        LayerVersion branch = branchWith("orders", "t_orders");
        SemanticTable model = model(branch, "orders");
        SemanticColumn el = element(model, "order_id", "order_id");
        columnDescriptionHelper.write(el.getVersionId(), el.getColumnId(), "예전 설명");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payload("tables", List.of(tableJson("orders", "t_orders", List.of(
                        columnJson("order_id", "order_id", "", null))))),
                ExportScope.SL);

        List<SemanticColumn> after = columnRepository.findByVersionIdAndTableIdOrderByNameAsc(model.getVersionId(), model.getTableId());
        columnDescriptionHelper.populate(after);
        assertThat(after).hasSize(1);
        assertThat(after.get(0).getDescription()).isNullOrEmpty();
        assertThat(count(summary, "columns", "descriptionsCleared")).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"absent", "null", "empty"})
    @DisplayName("I-IMP2: payload 가 빼거나 비운 semantic table description 은 지운다")
    void tableDescriptionAbsentOrEmpty_isCleared(String form) {
        LayerVersion branch = branchWith("orders", "t_orders");
        SemanticTable model = model(branch, "orders");
        model.update(null, "예전 설명", null, null, null);
        tableRepository.save(model);
        Map<String, Object> table = tableJson("orders", "t_orders", List.of());
        if (!form.equals("absent")) table.put("description", form.equals("null") ? null : "");

        exportImportService.mergeImport(branch.getVersionId(), payload("tables", List.of(table)), ExportScope.SL);

        assertThat(tableRepository.findById(new SemanticTable.PK(model.getTableId(), model.getVersionId()))
                .orElseThrow().getDescription()).isNullOrEmpty();
    }

    @Test
    @DisplayName("I-IMP2: payload 에 없는 expression / join 은 삭제된다 (물리 실체 없음)")
    void expressionAndJoinAbsentFromPayload_areDeleted() {
        LayerVersion branch = branchWith("orders", "t_orders");
        expressionRepository.save(SemanticExpression.builder().name("expression_" + System.nanoTime())
                .versionId(branch.getVersionId()).expr("sum(t_orders.amount)").build());
        joinRepository.save(SemanticJoin.builder().name("join_" + System.nanoTime())
                .versionId(branch.getVersionId()).expr("LEFT JOIN t_items ON t_orders.id = t_items.order_id").build());

        Map<String, Object> payload = payload("expressions", List.of());
        payload.put("joins", List.of());

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(), payload, ExportScope.SL);

        assertThat(expressionRepository.findByVersionIdOrderByExpressionIdAsc(branch.getVersionId())).isEmpty();
        assertThat(joinRepository.findByVersionIdOrderByNameAsc(branch.getVersionId())).isEmpty();
        assertThat(count(summary, "expressions", "deleted")).isEqualTo(1);
        assertThat(count(summary, "joins", "deleted")).isEqualTo(1);
    }

    @Test
    @DisplayName("I-IMP2: payload 에 없는 expression 둘이 서로 부르면 — 먼저 지운 쪽의 cascade 가 다른 쪽을 지워도 둘 다 삭제된다")
    void callingExpressionsAbsentFromPayload_areBothDeleted() {
        LayerVersion branch = branchWith("orders", "t_orders");
        expressionRepository.save(SemanticExpression.builder().name("b")
                .versionId(branch.getVersionId()).expr("t_orders.amount > 0").referenceable(true).build());
        expressionRepository.save(SemanticExpression.builder().name("c")
                .versionId(branch.getVersionId()).expr("t_orders.id = 1 AND EXPRESSION('b')").build());

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payload("expressions", List.of()), ExportScope.SL);

        assertThat(expressionRepository.findByVersionIdOrderByExpressionIdAsc(branch.getVersionId())).isEmpty();
        assertThat(count(summary, "expressions", "deleted")).isEqualTo(2);
    }

    @Test
    @DisplayName("I-IMP2: payload 에 없는 expression 을 payload 의 expression 이 (거슬러) 부르면 — 지우지 않고 warning, 부르는 쪽도 남는다")
    void absentExpressionCalledByPayloadExpression_isKeptWithWarning() {
        LayerVersion branch = branchWith("orders", "t_orders");
        expressionRepository.save(SemanticExpression.builder().name("b")
                .versionId(branch.getVersionId()).expr("t_orders.amount > 0").referenceable(true).build());
        expressionRepository.save(SemanticExpression.builder().name("c")
                .versionId(branch.getVersionId()).expr("t_orders.id = 1 AND EXPRESSION('b')").referenceable(true).build());
        expressionRepository.save(SemanticExpression.builder().name("d")
                .versionId(branch.getVersionId()).expr("COUNT(CASE WHEN EXPRESSION('c') THEN 1 END)").build());

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payload("expressions", List.of(Map.of("name", "d",
                        "expr", "SUM(CASE WHEN EXPRESSION('c') THEN 1 END)"))), ExportScope.SL);

        assertThat(expressionRepository.findByVersionIdOrderByExpressionIdAsc(branch.getVersionId()))
                .extracting(SemanticExpression::getName).containsExactlyInAnyOrder("b", "c", "d");
        assertThat(count(summary, "expressions", "deleted")).isZero();
        assertThat(warnings(summary)).anyMatch(w -> w.contains("'b'") && w.contains("남겼다"));
        assertThat(warnings(summary)).anyMatch(w -> w.contains("'c'") && w.contains("남겼다"));
    }

    @Test
    @DisplayName("I-IMP2: payload 에 없는 model 은 지우지 않고 warning — 그 element 는 EXCLUDED 강등")
    void tableAbsentFromPayload_isKeptWithWarning() {
        LayerVersion branch = branchWith("orders", "t_orders");
        model(branch, "orders");
        SemanticTable products = model(branch, "products");
        SemanticColumn productId = element(products, "product_id", "product_id");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payload("tables", List.of(tableJson("orders", "t_orders", List.of()))),
                ExportScope.SL);

        assertThat(tableRepository.findByVersionIdAndName(branch.getVersionId(), "products")).isPresent();
        assertThat(warnings(summary)).anyMatch(w -> w.contains("products") && w.contains("직접 삭제"));
        assertThat(columnRepository.findById(new SemanticColumn.PK(productId.getColumnId(), productId.getVersionId()))
                .orElseThrow().getVisibility()).isEqualTo(ColumnVisibility.EXCLUDED);
        assertThat(count(summary, "columns", "excluded")).isEqualTo(1);
    }

    @Test
    @DisplayName("I-IMP2a: tables 가 빈 배열이면 진술이다 — 모든 model 은 남고 그 element 는 모두 EXCLUDED 강등")
    void emptyTablesBlock_demotesEveryColumn() {
        LayerVersion branch = branchWith("orders", "t_orders");
        SemanticTable orders = model(branch, "orders");
        SemanticColumn orderId = element(orders, "order_id", "order_id");
        SemanticColumn amount = element(orders, "amount", "amount");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payload("tables", List.of()), ExportScope.SL);

        assertThat(tableRepository.findByVersionIdAndName(branch.getVersionId(), "orders")).isPresent();
        assertThat(List.of(orderId, amount)).allSatisfy(el -> assertThat(columnRepository
                .findById(new SemanticColumn.PK(el.getColumnId(), el.getVersionId())).orElseThrow().getVisibility())
                .isEqualTo(ColumnVisibility.EXCLUDED));
        assertThat(count(summary, "columns", "excluded")).isEqualTo(2);
    }

    // ===== I-IMP2a 블록 키 부재 = 무진술 =====

    @Test
    @DisplayName("I-IMP2a: expressions 키가 아예 없으면 기존 expression 을 건드리지 않는다")
    void absentBlockKey_isNoOp() {
        LayerVersion branch = branchWith("orders", "t_orders");
        expressionRepository.save(SemanticExpression.builder().name("expression_" + System.nanoTime())
                .versionId(branch.getVersionId()).expr("sum(t_orders.amount)").build());

        exportImportService.mergeImport(branch.getVersionId(),
                payload("tables", List.of(tableJson("orders", "t_orders", List.of()))),
                ExportScope.SL);

        assertThat(expressionRepository.findByVersionIdOrderByExpressionIdAsc(branch.getVersionId())).hasSize(1);
    }

    // ===== 상태 어휘 분리 =====

    @Test
    @DisplayName("I-IMP3: payload 의 visibility=DEPRECATED 는 무시하고 warning (import-from-db 전용)")
    void payloadDeprecated_isRejected() {
        LayerVersion branch = branchWith("orders", "t_orders");
        SemanticTable model = model(branch, "orders");
        SemanticColumn el = element(model, "order_id", "order_id");

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payload("tables", List.of(tableJson("orders", "t_orders", List.of(
                        columnJson("order_id", "order_id", null, "DEPRECATED"))))),
                ExportScope.SL);

        assertThat(columnRepository.findById(new SemanticColumn.PK(el.getColumnId(), el.getVersionId())).orElseThrow().getVisibility())
                .isEqualTo(ColumnVisibility.INCLUDED);
        assertThat(warnings(summary)).anyMatch(w -> w.contains("DEPRECATED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"INCLUDED", "EXCLUDED"})
    @DisplayName("I-IMP3: 이미 DEPRECATED 인 element 는 payload 의 INCLUDED/EXCLUDED 로 상태가 바뀌지 않고 warning")
    void deprecatedColumn_keepsStatus(String payloadVisibility) {
        LayerVersion branch = branchWith("orders", "t_orders");
        SemanticTable model = model(branch, "orders");
        SemanticColumn el = element(model, "order_id", "order_id");
        el.setVisibility(ColumnVisibility.DEPRECATED);
        columnRepository.save(el);

        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payload("tables", List.of(tableJson("orders", "t_orders", List.of(
                        columnJson("order_id", "order_id", null, payloadVisibility))))),
                ExportScope.SL);

        assertThat(columnRepository.findById(new SemanticColumn.PK(el.getColumnId(), el.getVersionId())).orElseThrow().getVisibility())
                .isEqualTo(ColumnVisibility.DEPRECATED);
        assertThat(warnings(summary)).anyMatch(w -> w.contains("order_id") && w.contains("DEPRECATED"));
    }

    // ===== Helpers =====

    private LayerVersion branchWith(String modelName, String tableName) {
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        return versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "sot-test-" + modelName, "import", "tester");
    }

    private SemanticTable model(LayerVersion version, String name) {
        return tableRepository.save(SemanticTable.builder()
                .versionId(version.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name(name)
                .tableName("t_" + name)
                .build());
    }

    private SemanticColumn element(SemanticTable model, String name, String column) {
        return columnRepository.save(SemanticColumn.builder()
                .versionId(model.getVersionId())
               .tableId(model.getTableId())
                .name(name)
                .column(column)
                .visibility(ColumnVisibility.INCLUDED)
                .type("VARCHAR")
                .build());
    }

    private List<String> columnsOf(SemanticTable model) {
        return columnRepository.findByVersionIdAndTableIdOrderByNameAsc(model.getVersionId(), model.getTableId()).stream()
                .map(SemanticColumn::getColumn).toList();
    }

    private Map<String, Object> tableJson(String name, String tableName, List<Map<String, Object>> elements) {
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("name", name);
        model.put("tableName", tableName);
        model.put("columns", elements);
        return model;
    }

    private Map<String, Object> columnJson(String name, String column, String description, String visibility) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("name", name);
        element.put("column", column);
        element.put("description", description);
        if (visibility != null) element.put("visibility", visibility);
        return element;
    }

    private Map<String, Object> payload(String key, Object value) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put(key, value);
        return payload;
    }

    @SuppressWarnings("unchecked")
    private int count(Map<String, Object> summary, String section, String field) {
        Map<String, Object> s = mapAt(summary, section);
        return ((Number) s.get(field)).intValue();
    }

    @SuppressWarnings("unchecked")
    private List<String> warnings(Map<String, Object> summary) {
        Object w = summary.get("warnings");
        return w == null ? new ArrayList<>() : (List<String>) w;
    }
}
