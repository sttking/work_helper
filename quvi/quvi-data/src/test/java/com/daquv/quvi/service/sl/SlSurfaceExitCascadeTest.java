package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Semantic Layer 에서 대상이 사라지거나 질의 표면에서 내려가면, 그 전이가 운영자
 *          편집이 아니라 JSON import 나 version diff 적용(merge·rebase·되돌리기)에서 일어나도 그 대상을
 *          가리키던 expression / join 이 함께 걷힌다.
 *
 * Rule: SL-I41, SL-IIMP2
 */
@DisplayName("질의 표면 이탈 cascade — import·diff 적용")
class SlSurfaceExitCascadeTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private SlVersionService versionService;
    @Autowired private SlExportImportService exportImportService;
    @Autowired private SlVersionDiffService diffService;
    @Autowired private SlVersionDiffApplyService applyService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;
    @Autowired private SemanticExpressionRepository expressionRepository;
    @PersistenceContext private EntityManager em;

    // ===== JSON import =====

    @Test
    @DisplayName("payload 에 없어 EXCLUDED 로 내린 컬럼의 expression 을 걷는다")
    void importDemotionByAbsence_walksDependents() {
        LayerVersion branch = branch();
        SemanticTable orders = model(branch.getVersionId());
        element(orders, "order_no", ColumnVisibility.INCLUDED);
        SemanticColumn amount = element(orders, "amount", ColumnVisibility.INCLUDED);
        expression(branch.getVersionId(), "총매출", "SUM(orders.amount)");

        // expressions 키가 없는 payload — import 가 expression 을 다시 만들지 않는다
        Map<String, Object> summary = exportImportService.mergeImport(branch.getVersionId(),
                payload("tables", List.of(tableJson(List.of(columnJson("order_no", null))))),
                ExportScope.SL);
        em.flush();
        em.clear();

        assertThat(visibilityOf(amount)).isEqualTo(ColumnVisibility.EXCLUDED);
        assertThat(expressionRepository.findByVersionIdOrderByExpressionIdAsc(branch.getVersionId())).isEmpty();
        assertThat(warnings(summary)).anyMatch(w -> w.contains("총매출"));
    }

    @Test
    @DisplayName("payload 가 visibility=EXCLUDED 로 내린 컬럼도 같이 걷는다 — payload 에 실린 식이라도 남기지 않는다")
    void importExplicitExclusion_walksPayloadExpression() {
        LayerVersion branch = branch();
        SemanticTable orders = model(branch.getVersionId());
        SemanticColumn amount = element(orders, "amount", ColumnVisibility.INCLUDED);

        Map<String, Object> payload = payload("tables", List.of(tableJson(List.of(
                columnJson("amount", ColumnVisibility.EXCLUDED.name())))));
        payload.put("expressions", List.of(Map.of("name", "총매출", "expr", "SUM(orders.amount)")));

        exportImportService.mergeImport(branch.getVersionId(), payload, ExportScope.SL);
        em.flush();
        em.clear();

        assertThat(visibilityOf(amount)).isEqualTo(ColumnVisibility.EXCLUDED);
        assertThat(expressionRepository.findByVersionIdOrderByExpressionIdAsc(branch.getVersionId())).isEmpty();
    }

    // ===== version diff 적용 =====

    @Test
    @DisplayName("element 숨김만 골라 적용해도 대상 version 의 expression 을 걷는다")
    void diffLoweringOnly_walksTargetDependents() {
        LayerVersion main = version(1, "main-src");
        LayerVersion branch = version(2, "branch");
        LayerVersion newMain = version(3, "main-new");
        seed(main, ColumnVisibility.INCLUDED);
        seed(branch, ColumnVisibility.EXCLUDED);
        SemanticColumn amount = seed(newMain, ColumnVisibility.INCLUDED);
        expression(newMain.getVersionId(), "총매출", "SUM(orders.amount)");
        em.flush();
        em.clear();

        applyService.applyDiff(only(DiffCategory.COLUMN, diffService.diffVersions(main.getVersionId(), branch.getVersionId())),
                newMain.getVersionId(), branch.getVersionId());
        em.flush();
        em.clear();

        assertThat(visibilityOf(amount)).isEqualTo(ColumnVisibility.EXCLUDED);
        assertThat(expressionRepository.findByVersionIdOrderByExpressionIdAsc(newMain.getVersionId())).isEmpty();
    }

    @Test
    @DisplayName("같은 diff 가 고쳐 대상을 더는 가리키지 않게 된 expression 은 걷지 않는다")
    void diffLowering_keepsExpressionTheDiffRewrote() {
        LayerVersion main = version(1, "main-src");
        LayerVersion branch = version(2, "branch");
        LayerVersion newMain = version(3, "main-new");
        seed(main, ColumnVisibility.INCLUDED);
        expression(main.getVersionId(), "주문수", "COUNT(orders.amount)");
        seed(branch, ColumnVisibility.EXCLUDED);
        expression(branch.getVersionId(), "주문수", "COUNT(orders.order_no)");
        seed(newMain, ColumnVisibility.INCLUDED);
        expression(newMain.getVersionId(), "주문수", "COUNT(orders.amount)");
        em.flush();
        em.clear();

        SlDiffResult diff = diffService.diffVersions(main.getVersionId(), branch.getVersionId());
        applyService.applyDiff(diff, newMain.getVersionId(), branch.getVersionId());
        em.flush();
        em.clear();

        assertThat(expressionRepository.findByVersionIdOrderByExpressionIdAsc(newMain.getVersionId()))
                .extracting(SemanticExpression::getExpr)
                .containsExactly("COUNT(orders.order_no)");
    }

    @Test
    @DisplayName("diff 가 지운 element 와 expression 은 대상 version 에서도 사라진다")
    void diffDeletion_removesTargets() {
        LayerVersion main = version(1, "main-src");
        LayerVersion branch = version(2, "branch");
        LayerVersion newMain = version(3, "main-new");
        seed(main, ColumnVisibility.DEPRECATED);
        expression(main.getVersionId(), "주문건수", "COUNT(orders.order_no)");
        SemanticTable branchOrders = model(branch.getVersionId());
        element(branchOrders, "order_no", ColumnVisibility.INCLUDED);
        SemanticColumn amount = seed(newMain, ColumnVisibility.DEPRECATED);
        expression(newMain.getVersionId(), "주문건수", "COUNT(orders.order_no)");
        em.flush();
        em.clear();

        SlDiffResult diff = diffService.diffVersions(main.getVersionId(), branch.getVersionId());
        applyService.applyDiff(diff, newMain.getVersionId(), branch.getVersionId());
        em.flush();
        em.clear();

        assertThat(columnRepository.findById(new SemanticColumn.PK(amount.getColumnId(), newMain.getVersionId()))).isEmpty();
        assertThat(expressionRepository.findByVersionIdOrderByExpressionIdAsc(newMain.getVersionId())).isEmpty();
    }

    // ===== Helpers =====

    private LayerVersion branch() {
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        return versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), "surface-exit", "import", "tester");
    }

    private LayerVersion version(int v, String branchName) {
        return versionRepository.save(LayerVersion.builder()
                .universeId(universeIdFor(DB_CONN_ID))
                .version(v).branchName(branchName)
                .status(LayerVersionStatus.ACTIVE).build());
    }

    /** orders(order_no, amount) 를 심고 amount 를 돌려준다. */
    private SemanticColumn seed(LayerVersion version, ColumnVisibility amountVisibility) {
        SemanticTable orders = model(version.getVersionId());
        element(orders, "order_no", ColumnVisibility.INCLUDED);
        return element(orders, "amount", amountVisibility);
    }

    private SemanticTable model(Long versionId) {
        return tableRepository.save(SemanticTable.builder()
                .versionId(versionId)
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("orders")
                .tableName("orders")
                .build());
    }

    private SemanticColumn element(SemanticTable model, String column, ColumnVisibility visibility) {
        return columnRepository.save(SemanticColumn.builder()
                .versionId(model.getVersionId())
                .tableId(model.getTableId())
                .name(column)
                .column(column)
                .type("VARCHAR")
                .visibility(visibility)
                .build());
    }

    private SemanticExpression expression(Long versionId, String name, String expr) {
        return expressionRepository.save(SemanticExpression.builder()
                .versionId(versionId).name(name).expr(expr).build());
    }

    private ColumnVisibility visibilityOf(SemanticColumn element) {
        return columnRepository.findById(new SemanticColumn.PK(element.getColumnId(), element.getVersionId()))
                .orElseThrow().getVisibility();
    }

    private static SlDiffResult only(DiffCategory category, SlDiffResult diff) {
        List<DiffEntry> entries = diff.getEntries().stream().filter(e -> e.getCategory() == category).toList();
        return SlDiffResult.builder().summary(diff.getSummary()).entries(entries).build();
    }

    private static Map<String, Object> tableJson(List<Map<String, Object>> elements) {
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("name", "orders");
        model.put("tableName", "orders");
        model.put("columns", elements);
        return model;
    }

    private static Map<String, Object> columnJson(String column, String visibility) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("name", column);
        element.put("column", column);
        if (visibility != null) element.put("visibility", visibility);
        return element;
    }

    private static Map<String, Object> payload(String key, Object value) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put(key, value);
        return payload;
    }

    @SuppressWarnings("unchecked")
    private static List<String> warnings(Map<String, Object> summary) {
        Object w = summary.get("warnings");
        return w == null ? new ArrayList<>() : (List<String>) w;
    }
}
