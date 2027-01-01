package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlMergeCheckService;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.service.sl.expr.SlExprWrapper;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.entity.SemanticJoin;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.PrSelectedEntryRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 부분 merge·PR merge 에서 고른 신규 element·Access Rule·join 은 그것이
 * 딛는 신규 model 을 함께 데려간다. diff 의 model·element·Access Rule 키는 소스로 한정돼 있으므로("table:3:orders")
 * 부모를 "table:<이름>" 으로 지어 찾으면 늘 놓치고, model 없이 적용된 element 는 아무 말 없이 버려진 채 merge 가
 * 성공으로 끝난다. 같은 이름의 다른 소스 테이블은 끌려오지 않는다. 지운 model 은 그것을 끝점으로 든 지운 join 을 함께
 * 데려가는데, join 이름은 자유 텍스트라 끝점은 join 이 아직 있는 출발 version 에서 expr 로 읽는다.
 *
 * Rule: SV-C15, SV-A11
 */
@ExtendWith(MockitoExtension.class)
class SlMergeDependencyExpansionTest {

    private static final Long BASE = 6L;
    private static final Long BRANCH = 7L;
    private static final Long SOURCE = 3L;
    private static final Long OTHER_SOURCE = 4L;

    @Mock private LayerVersionRepository versionRepository;
    @Mock private PrSelectedEntryRepository prSelectedEntryRepository;
    @Mock private SlVersionDiffService diffService;
    @Mock private SemanticTableRepository tableRepository;
    @Mock private SemanticJoinRepository joinRepository;
    @Mock private JoinExprAnalyzer joinExprAnalyzer;
    @Mock private SlAnalyzerContext slAnalyzerContext;
    @Mock private UniverseSourceRepository universeSourceRepository;
    @Mock private DbSourceRepository dbConnectionRepository;
    @Mock private InformationSchemaService informationSchemaService;

    private SlMergeCheckService service;

    @BeforeEach
    void setUp() {
        SemanticTablePhysicalTables physicalTables = new SemanticTablePhysicalTables(
                tableRepository, universeSourceRepository, dbConnectionRepository, informationSchemaService);
        service = new SlMergeCheckService(versionRepository, prSelectedEntryRepository, diffService,
                tableRepository, joinRepository, new SlJoinEndpoints(joinExprAnalyzer, slAnalyzerContext),
                physicalTables);
    }

    /** diff 가 짓는 것과 같은 키 — 소스를 드는 항목은 소스로 한정된다. */
    private static DiffEntry entry(DiffCategory category, String name, DiffStatus status, Long sourceId) {
        DiffEntry e = DiffEntry.builder().category(category).name(name).status(status).sourceId(sourceId).build();
        e.setEntryKey(SlVersionDiffService.buildEntryKey(e, false));
        return e;
    }

    private static SemanticTable model(Long tableId, String name, String tableName) {
        SemanticTable m = SemanticTable.builder().versionId(BRANCH).universeSourceId(SOURCE)
                .name(name).tableName(tableName).build();
        ReflectionTestUtils.setField(m, "tableId", tableId);
        return m;
    }

    @Test
    @DisplayName("신규 element 하나만 골라도 그 신규 model 이 함께 온다 — 다른 소스의 동명 model 은 오지 않는다")
    void addedColumnPullsItsOwnSourcesTable() {
        List<DiffEntry> entries = List.of(
                entry(DiffCategory.TABLE, "orders", DiffStatus.ADDED, SOURCE),
                entry(DiffCategory.TABLE, "orders", DiffStatus.ADDED, OTHER_SOURCE),
                entry(DiffCategory.COLUMN, "orders.amount", DiffStatus.ADDED, SOURCE));

        Set<String> expanded = service.expandWithDependencies(Set.of("column:3:orders.amount"), entries, BASE, BRANCH);

        assertThat(expanded).containsExactlyInAnyOrder("column:3:orders.amount", "table:3:orders");
    }

    @Test
    @DisplayName("신규 model 의 Access Rule 을 고르면 그 model 이 함께 온다")
    void addedAccessRulePullsItsTable() {
        List<DiffEntry> entries = List.of(
                entry(DiffCategory.TABLE, "orders", DiffStatus.ADDED, SOURCE),
                entry(DiffCategory.ACCESS_RULE, "orders", DiffStatus.ADDED, SOURCE));

        Set<String> expanded = service.expandWithDependencies(Set.of("rls:3:orders"), entries, BASE, BRANCH);

        assertThat(expanded).containsExactlyInAnyOrder("rls:3:orders", "table:3:orders");
    }

    @Test
    @DisplayName("신규 join 은 expr 이 참조하는 신규 model 을 데려온다 — 술어 조각의 한정자도 참조다")
    void addedJoinPullsTheNewTablesItsExprReferences() {
        String expr = "orders.id = pay.order_id";
        when(joinRepository.findByVersionIdAndName(BRANCH, "orders_pay"))
                .thenReturn(Optional.of(SemanticJoin.builder().versionId(BRANCH).name("orders_pay").expr(expr).build()));
        when(joinExprAnalyzer.analyze(BRANCH, expr)).thenAnswer(inv ->
                new SqlAnalysisService(null, "postgres").analyze(SlExprWrapper.wrapJoin(expr), false));
        when(tableRepository.findByVersionIdOrderByNameAsc(BRANCH))
                .thenReturn(List.of(model(1L, "orders", "orders"), model(2L, "pay", "pay")));
        List<DiffEntry> entries = List.of(
                entry(DiffCategory.TABLE, "orders", DiffStatus.ADDED, SOURCE),
                entry(DiffCategory.TABLE, "pay", DiffStatus.MODIFIED, SOURCE),
                entry(DiffCategory.JOIN, "orders_pay", DiffStatus.ADDED, null));

        Set<String> expanded = service.expandWithDependencies(Set.of("join:orders_pay"), entries, BASE, BRANCH);

        assertThat(expanded).containsExactlyInAnyOrder("join:orders_pay", "table:3:orders");
    }

    @Test
    @DisplayName("Join 이 짚은 물리 이름을 다른 schema 의 신규 Semantic Table 둘이 함께 들면 둘 다 데려온다 — Semantic Table Owner 요건과 같은 끝점이다")
    void addedJoinOnSharedPhysicalNamePullsEverySide() {
        String expr = "orders.id = pay.order_id";
        when(joinRepository.findByVersionIdAndName(BRANCH, "orders_pay"))
                .thenReturn(Optional.of(SemanticJoin.builder().versionId(BRANCH).name("orders_pay").expr(expr).build()));
        when(joinExprAnalyzer.analyze(BRANCH, expr)).thenAnswer(inv ->
                new SqlAnalysisService(null, "postgres").analyze(SlExprWrapper.wrapJoin(expr), false));
        SemanticTable salesOrders = model(1L, "sales_orders", "orders");
        ReflectionTestUtils.setField(salesOrders, "schemaName", "sales");
        SemanticTable archiveOrders = model(2L, "archive_orders", "orders");
        ReflectionTestUtils.setField(archiveOrders, "schemaName", "archive");
        when(tableRepository.findByVersionIdOrderByNameAsc(BRANCH))
                .thenReturn(List.of(salesOrders, archiveOrders, model(3L, "pay", "pay")));
        List<DiffEntry> entries = List.of(
                tableEntry("orders", "sales"),
                tableEntry("orders", "archive"),
                entry(DiffCategory.TABLE, "pay", DiffStatus.MODIFIED, SOURCE),
                entry(DiffCategory.JOIN, "orders_pay", DiffStatus.ADDED, null));

        Set<String> expanded = service.expandWithDependencies(Set.of("join:orders_pay"), entries, BASE, BRANCH);

        assertThat(expanded).containsExactlyInAnyOrder("join:orders_pay",
                tableEntry("orders", "sales").getEntryKey(), tableEntry("orders", "archive").getEntryKey());
    }

    @Test
    @DisplayName("Join 끝점 분석이 BusinessException 이 아닌 예외로 실패해도 확장은 터지지 않고 Join 만 남는다")
    void joinAnalysisFailureOfAnyKindLeavesTheJoinAlone() {
        String expr = "orders.id = pay.order_id";
        when(joinRepository.findByVersionIdAndName(BRANCH, "orders_pay"))
                .thenReturn(Optional.of(SemanticJoin.builder().versionId(BRANCH).name("orders_pay").expr(expr).build()));
        when(joinExprAnalyzer.analyze(BRANCH, expr)).thenThrow(new IllegalStateException("manifest 로드 실패"));
        List<DiffEntry> entries = List.of(
                entry(DiffCategory.TABLE, "orders", DiffStatus.ADDED, SOURCE),
                entry(DiffCategory.JOIN, "orders_pay", DiffStatus.ADDED, null));

        Set<String> expanded = service.expandWithDependencies(Set.of("join:orders_pay"), entries, BASE, BRANCH);

        assertThat(expanded).containsExactly("join:orders_pay");
    }

    @Test
    @DisplayName("지운 Semantic Table 은 expr 이 그것을 짚는 지운 Join 을 데려온다 — 이름이 아니라 base 의 expr 로 가린다")
    void deletedTablePullsTheDeletedJoinsWhoseExprReferencesIt() {
        String touching = "orders.id = pay.order_id";
        String notTouching = "customers.id = pay.customer_id";
        // 이름은 끝점을 말하지 않는다 — 앞의 것은 "A -> B" 꼴이 아니고, 뒤의 것은 이름에 orders 를 들었지만 짚지 않는다.
        when(joinRepository.findByVersionIdAndName(BASE, "order_payment"))
                .thenReturn(Optional.of(SemanticJoin.builder().versionId(BASE).name("order_payment").expr(touching).build()));
        when(joinRepository.findByVersionIdAndName(BASE, "orders -> customers"))
                .thenReturn(Optional.of(SemanticJoin.builder().versionId(BASE).name("orders -> customers").expr(notTouching).build()));
        when(joinExprAnalyzer.analyze(eq(BASE), anyString()))
                .thenAnswer(inv -> new SqlAnalysisService(null, "postgres")
                        .analyze(SlExprWrapper.wrapJoin(inv.getArgument(1)), false));
        when(tableRepository.findByVersionIdOrderByNameAsc(BASE)).thenReturn(List.of(
                model(1L, "orders", "orders"), model(2L, "pay", "pay"), model(3L, "customers", "customers")));
        List<DiffEntry> entries = List.of(
                entry(DiffCategory.TABLE, "orders", DiffStatus.DELETED, SOURCE),
                entry(DiffCategory.JOIN, "order_payment", DiffStatus.DELETED, null),
                entry(DiffCategory.JOIN, "orders -> customers", DiffStatus.DELETED, null));

        Set<String> expanded = service.expandWithDependencies(Set.of("table:3:orders"), entries, BASE, BRANCH);

        assertThat(expanded).containsExactlyInAnyOrder("table:3:orders", "join:order_payment");
    }

    private static DiffEntry tableEntry(String name, String schema) {
        DiffEntry e = DiffEntry.builder().category(DiffCategory.TABLE).name(name).status(DiffStatus.ADDED)
                .sourceId(SOURCE).schemaName(schema).build();
        e.setEntryKey(SlVersionDiffService.buildEntryKey(e, true));
        return e;
    }
}
