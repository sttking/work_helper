package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlMergeEvalCaseCascadeService;
import com.daquv.quvi.service.sl.expr.ExprReferences;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.dto.sl.SlDiffResult.FieldChange;
import com.daquv.quvi.dto.sl.EvalCaseMergeCascadeDto;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — SL merge 는 Eval Case 를 지우지도 고치지도 않는다. 영향 계산은 merge 가 지우는 Model·Element 를
 *          Gold SQL 이 참조하는 Eval Case 를 알려 줄 뿐이다 — Eval Case 는 version 을 비교하는 자라, Semantic Layer 를
 *          따라 움직이면 그것으로 Semantic Layer 를 채점할 수 없다.
 *            (1) Empty diff / dbConnectionId null / 영향 불가능 항목만 (PROMPT MODIFIED 등) → empty dto.
 *            (2) **이름 변경**: 옛 이름을 쓴 Eval Case 가 영향 목록에 오르고, 물리 이름으로 쓴 Eval Case 는 오르지 않는다
 *                (처음 감쌀 때 옛 이름은 물리 이름이라 이름 변경으로 치지 않는다).
 *            (3) **Model delete**: 참조하는 Eval Case 가 영향 목록에 이유와 함께 오른다.
 *            (4) 영향 계산은 어떤 쓰기도 하지 않는다.
 *            (5) 같은 이름의 테이블이 schema 마다 있으면 지워지는 항목이 든 schema 의 model 로 영향을 적는다.
 *            (6) 한정자 없이 쓴 컬럼도 문장이 읽는 테이블이 그 semantic table 하나뿐이거나 그 이름을 가진 semantic table 이
 *                하나뿐이면 그 semantic table 의 Semantic Column 삭제·이름 변경 영향에 오른다.
 *            (7) "이 Branch 에서 고침" 은 Branch 가 그 Eval Case 를 지웠거나 Gold SQL 이 사라지는 이름을 더는 쓰지 않을 때만
 *                붙는다 — 질문만 고쳤거나, 고친 Gold 가 아직 그 이름을 쓰거나, 읽지 못하면 붙지 않는다.
 *
 * Rule: SL-C5, SL-I45
 */
@ExtendWith(MockitoExtension.class)
class SlMergeEvalCaseCascadeServiceTest {

    private static final Long CURRENT_MAIN_ID = 100L;
    private static final Long UNIVERSE_ID = 7L;

    @Mock private SlCascadeService cascadeService;
    @Mock private EvalCaseRepository evalCaseRepository;
    @Mock private SemanticTableRepository tableRepository;
    @Mock private SemanticColumnRepository columnRepository;
    @Mock private TextStoreService textStoreService;

    @InjectMocks
    private SlMergeEvalCaseCascadeService service;

    private EvalCase sampleTest;

    @BeforeEach
    void setUp() {
        sampleTest = EvalCase.builder()
                .id(42)
                .displayNo(3)
                .build();
        // inputQuestion 은 text_store(EVAL_CASE) — computeImpact 가 readBatch 로 읽는다 (v1.10.6).
        // lenient: empty-diff 경로는 readBatch 까지 안 가므로 unnecessary-stub 회피.
        lenient().when(textStoreService.readBatch(
                eq(TextStoreEntityType.EVAL_CASE), any(), eq("inputQuestion")))
                .thenReturn(Map.of("42", "What is total inventory?"));
    }

    // ===== empty diff =====

    @Test
    @DisplayName("빈 diff면 empty dto 반환 (외부 호출 없음)")
    void emptyDiff_returnsEmpty() {
        SlDiffResult emptyDiff = SlDiffResult.builder().entries(List.of()).build();

        EvalCaseMergeCascadeDto result = service.computeImpact(CURRENT_MAIN_ID, UNIVERSE_ID, emptyDiff);

        assertThat(result.isEmpty()).isTrue();
        assertThat(result.getAffected()).isEmpty();
    }

    @Test
    @DisplayName("dbConnectionId가 null이면 즉시 empty (cascade 진입 안 함)")
    void nullDbConnection_returnsEmpty() {
        SlDiffResult diff = singleTableRenameDiff("orders", "old_name", "new_name");

        EvalCaseMergeCascadeDto result = service.computeImpact(CURRENT_MAIN_ID, null, diff);

        assertThat(result.isEmpty()).isTrue();
    }

    @Test
    @DisplayName("Rename/Delete entry가 없는 diff (예: PROMPT MODIFIED만)면 empty")
    void noCascadableEntries_returnsEmpty() {
        SlDiffResult diff = SlDiffResult.builder().entries(List.of(
                DiffEntry.builder()
                        .category(DiffCategory.PROMPT)
                        .name("p1")
                        .status(DiffStatus.MODIFIED)
                        .changes(List.of(fieldChange("content", "a", "b")))
                        .build()
        )).build();

        EvalCaseMergeCascadeDto result = service.computeImpact(CURRENT_MAIN_ID, UNIVERSE_ID, diff);

        assertThat(result.isEmpty()).isTrue();
    }

    // ===== Model rename — Gold 는 쓴 이름 그대로라 옛 이름을 쓴 Eval Case 가 영향으로 오른다 =====

    @Test
    @DisplayName("Model rename: 옛 이름을 쓴 Eval Case 가 영향 목록에 이유와 함께 오른다")
    void tableRename_listsTheTestThatUsesTheOldName() {
        SemanticTable model = SlTestFixtures.createTable(1L, CURRENT_MAIN_ID, "orders_old", "orders");
        when(tableRepository.findByVersionIdOrderByNameAsc(CURRENT_MAIN_ID))
                .thenReturn(List.of(model));
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(CURRENT_MAIN_ID))
                .thenReturn(List.of(sampleTest));
        when(cascadeService.buildEvalCaseReferenceCache(eq(CURRENT_MAIN_ID), any()))
                .thenReturn(cacheWith(sampleTest.getId(),
                        List.of("orders_old"),
                        List.of(new ColumnRef("orders_old", "amount"))));

        SlDiffResult diff = singleTableRenameDiff("orders", "orders_old", "orders_new");

        EvalCaseMergeCascadeDto result = service.computeImpact(CURRENT_MAIN_ID, UNIVERSE_ID, diff);

        assertThat(result.getAffected()).hasSize(1);
        assertThat(result.getAffected().get(0).getReason()).contains("orders_old").contains("orders_new");
        verify(textStoreService, never()).read(eq(TextStoreEntityType.EVAL_CASE), anyString(), eq("goldSql"));
    }

    @Test
    @DisplayName("Model rename: 물리 이름으로 쓴 Eval Case 는 rename 뒤에도 풀리므로 영향에 오르지 않는다")
    void tableRename_doesNotListTheTestThatUsesThePhysicalName() {
        SemanticTable model = SlTestFixtures.createTable(1L, CURRENT_MAIN_ID, "orders_old", "orders");
        when(tableRepository.findByVersionIdOrderByNameAsc(CURRENT_MAIN_ID))
                .thenReturn(List.of(model));
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(CURRENT_MAIN_ID))
                .thenReturn(List.of(sampleTest));
        when(cascadeService.buildEvalCaseReferenceCache(eq(CURRENT_MAIN_ID), any()))
                .thenReturn(cacheWith(sampleTest.getId(),
                        List.of("orders"),
                        List.of(new ColumnRef("orders", "amount"))));

        SlDiffResult diff = singleTableRenameDiff("orders", "orders_old", "orders_new");

        EvalCaseMergeCascadeDto result = service.computeImpact(CURRENT_MAIN_ID, UNIVERSE_ID, diff);

        assertThat(result.isEmpty()).isTrue();
    }

    @Test
    @DisplayName("Model rename: 감싸지 않은 Model 을 처음 감싸면(옛 이름 = 물리 이름) 물리 이름으로 쓴 Eval Case 는 영향에 오르지 않는다")
    void tableFirstWrap_doesNotListTheTestThatUsesThePhysicalName() {
        SemanticTable model = SlTestFixtures.createTable(1L, CURRENT_MAIN_ID, "orders", "orders");
        when(tableRepository.findByVersionIdOrderByNameAsc(CURRENT_MAIN_ID))
                .thenReturn(List.of(model));

        SlDiffResult diff = singleTableRenameDiff("orders", "orders", "customer_orders");

        EvalCaseMergeCascadeDto result = service.computeImpact(CURRENT_MAIN_ID, UNIVERSE_ID, diff);

        assertThat(result.isEmpty()).isTrue();
        verify(evalCaseRepository, never()).findByVersionIdOrderByIdAsc(any());
    }

    @Test
    @DisplayName("Element rename: 처음 감싸면(옛 이름 = 물리 이름) 물리 이름으로 쓴 Eval Case 는 영향에 오르지 않는다")
    void columnFirstWrap_doesNotListTheTestThatUsesThePhysicalName() {
        SemanticTable model = SlTestFixtures.createTable(1L, CURRENT_MAIN_ID, "orders", "orders");
        when(tableRepository.findByVersionIdOrderByNameAsc(CURRENT_MAIN_ID))
                .thenReturn(List.of(model));

        SlDiffResult diff = SlDiffResult.builder().entries(List.of(
                DiffEntry.builder()
                        .category(DiffCategory.COLUMN)
                        .name("orders.amount")
                        .entryKey("column:orders.amount")
                        .status(DiffStatus.MODIFIED)
                        .changes(List.of(fieldChange("name", "amount", "order_amount")))
                        .build()
        )).build();

        EvalCaseMergeCascadeDto result = service.computeImpact(CURRENT_MAIN_ID, UNIVERSE_ID, diff);

        assertThat(result.isEmpty()).isTrue();
    }

    // ===== Model delete =====

    @Test
    @DisplayName("Model delete: 참조하는 Eval Case 가 영향 목록에 이유와 함께 오른다")
    void tableDelete_listsTheAffectedTest() {
        SemanticTable model = SlTestFixtures.createTable(1L, CURRENT_MAIN_ID, "orders_wrap", "orders");
        when(tableRepository.findByVersionIdOrderByNameAsc(CURRENT_MAIN_ID))
                .thenReturn(List.of(model));
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(CURRENT_MAIN_ID))
                .thenReturn(List.of(sampleTest));

        SlCascadeService.EvalCaseReferenceCache cache = cacheWith(sampleTest.getId(),
                List.of("orders_wrap"),
                List.of(new ColumnRef("orders_wrap", "amount")));
        when(cascadeService.buildEvalCaseReferenceCache(eq(CURRENT_MAIN_ID), any())).thenReturn(cache);

        SlDiffResult diff = SlDiffResult.builder().entries(List.of(
                DiffEntry.builder()
                        .category(DiffCategory.TABLE)
                        .name("orders")  // tableName
                        .entryKey("table:orders")
                        .status(DiffStatus.DELETED)
                        .build()
        )).build();

        EvalCaseMergeCascadeDto result = service.computeImpact(CURRENT_MAIN_ID, UNIVERSE_ID, diff);

        assertThat(result.getAffected()).hasSize(1);
        EvalCaseMergeCascadeDto.AffectedTest del = result.getAffected().get(0);
        assertThat(del.getEvalCaseId()).isEqualTo(42);
        assertThat(del.getDisplayNo()).isEqualTo(3);
        assertThat(del.getReason()).contains("orders_wrap");
        assertThat(del.getDeletedEntityKey()).isEqualTo("table:orders");
    }

    @Test
    @DisplayName("Model delete: 같은 이름의 테이블이 schema 마다 있으면 항목이 든 schema 의 model 로 영향을 적는다")
    void tableDelete_sameTableNameInTwoSchemas_namesTheDeletedOne() {
        // 둘 다 같은 소스의 orders — 이름만으로 고르면 나중에 읽힌 쪽이 이겨 엉뚱한 model 이 지워진다고 보인다.
        SemanticTable hr = SlTestFixtures.createTableFull(1L, CURRENT_MAIN_ID, "hr_orders", null, null, "hr", "orders");
        SemanticTable sales = SlTestFixtures.createTableFull(2L, CURRENT_MAIN_ID, "sales_orders", null, null, "sales",
                "orders");
        ReflectionTestUtils.setField(service, "physicalTables", new SemanticTablePhysicalTables(tableRepository,
                mock(UniverseSourceRepository.class), mock(DbSourceRepository.class),
                mock(InformationSchemaService.class)));
        when(tableRepository.findByVersionIdOrderByNameAsc(CURRENT_MAIN_ID)).thenReturn(List.of(hr, sales));
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(CURRENT_MAIN_ID)).thenReturn(List.of(sampleTest));
        when(cascadeService.buildEvalCaseReferenceCache(eq(CURRENT_MAIN_ID), any())).thenReturn(cacheWith(
                sampleTest.getId(), List.of("orders"), List.of(new ColumnRef("orders", "emp_id"))));

        SlDiffResult diff = SlDiffResult.builder().entries(List.of(
                DiffEntry.builder()
                        .category(DiffCategory.TABLE)
                        .name("orders")
                        .sourceId(SlTestFixtures.UNIVERSE_SOURCE_ID)
                        .schemaName("hr")
                        .entryKey("table:" + SlTestFixtures.UNIVERSE_SOURCE_ID + ":.hr:orders")
                        .status(DiffStatus.DELETED)
                        .build()
        )).build();

        EvalCaseMergeCascadeDto result = service.computeImpact(CURRENT_MAIN_ID, UNIVERSE_ID, diff);

        assertThat(result.getAffected()).hasSize(1);
        assertThat(result.getAffected().get(0).getReason()).contains("hr_orders").doesNotContain("sales_orders");
    }

    // ===== Semantic Column delete·rename — 한정자 없이 쓴 컬럼 =====

    @Test
    @DisplayName("Semantic Column delete: 단일 테이블 Gold 가 한정자 없이 쓴 컬럼도 영향 목록에 오른다")
    void columnDelete_unqualifiedInSingleTableGold_listsTheTest() {
        SemanticTable model = SlTestFixtures.createTable(1L, CURRENT_MAIN_ID, "orders", "orders");
        when(tableRepository.findByVersionIdOrderByNameAsc(CURRENT_MAIN_ID)).thenReturn(List.of(model));
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(CURRENT_MAIN_ID)).thenReturn(List.of(sampleTest));
        // SELECT amount FROM orders
        when(cascadeService.buildEvalCaseReferenceCache(eq(CURRENT_MAIN_ID), any())).thenReturn(cacheWith(
                sampleTest.getId(), List.of("orders"), List.of(new ColumnRef(null, "amount"))));

        EvalCaseMergeCascadeDto result = service.computeImpact(CURRENT_MAIN_ID, UNIVERSE_ID,
                columnDeleteDiff("orders", "amount"));

        assertThat(result.getAffected()).hasSize(1);
        assertThat(result.getAffected().get(0).getReason()).contains("orders.amount");
        assertThat(result.getAffected().get(0).getDeletedEntityKey()).isEqualTo("column:orders.amount");
    }

    @Test
    @DisplayName("Semantic Column delete: 여러 테이블을 읽는 Gold 의 한정자 없는 컬럼은 그 이름을 가진 semantic table 이 하나뿐일 때 오른다")
    void columnDelete_unqualifiedSoleOwnerInJoinGold_listsTheTest() {
        SemanticTable orders = SlTestFixtures.createTable(1L, CURRENT_MAIN_ID, "orders", "orders");
        SemanticTable customers = SlTestFixtures.createTable(2L, CURRENT_MAIN_ID, "customers", "customers");
        when(tableRepository.findByVersionIdOrderByNameAsc(CURRENT_MAIN_ID)).thenReturn(List.of(orders, customers));
        when(columnRepository.findByVersionIdOrderByNameAsc(CURRENT_MAIN_ID)).thenReturn(List.of(
                SlTestFixtures.createColumn(10L, 1L, "amount", "amount"),
                SlTestFixtures.createColumn(20L, 2L, "region", "region")));
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(CURRENT_MAIN_ID)).thenReturn(List.of(sampleTest));
        // SELECT region, SUM(amount) FROM orders o JOIN customers c ON o.customer_id = c.id GROUP BY region
        when(cascadeService.buildEvalCaseReferenceCache(eq(CURRENT_MAIN_ID), any())).thenReturn(cacheWith(
                sampleTest.getId(), List.of("orders", "customers"),
                List.of(new ColumnRef(null, "region"), new ColumnRef(null, "amount"),
                        new ColumnRef("orders", "customer_id"), new ColumnRef("customers", "id"))));

        EvalCaseMergeCascadeDto result = service.computeImpact(CURRENT_MAIN_ID, UNIVERSE_ID,
                columnDeleteDiff("orders", "amount"));

        assertThat(result.getAffected()).hasSize(1);
        assertThat(result.getAffected().get(0).getReason()).contains("orders.amount");
    }

    @Test
    @DisplayName("Semantic Column delete: 다른 semantic table 만 읽는 Gold 의 같은 이름 컬럼은 오르지 않는다")
    void columnDelete_unqualifiedSameNameOfAnotherTable_isNotListed() {
        SemanticTable orders = SlTestFixtures.createTable(1L, CURRENT_MAIN_ID, "orders", "orders");
        SemanticTable invoices = SlTestFixtures.createTable(2L, CURRENT_MAIN_ID, "invoices", "invoices");
        when(tableRepository.findByVersionIdOrderByNameAsc(CURRENT_MAIN_ID)).thenReturn(List.of(orders, invoices));
        when(columnRepository.findByVersionIdOrderByNameAsc(CURRENT_MAIN_ID)).thenReturn(List.of(
                SlTestFixtures.createColumn(10L, 1L, "amount", "amount"),
                SlTestFixtures.createColumn(20L, 2L, "amount", "amount")));
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(CURRENT_MAIN_ID)).thenReturn(List.of(sampleTest));
        // SELECT amount FROM invoices
        when(cascadeService.buildEvalCaseReferenceCache(eq(CURRENT_MAIN_ID), any())).thenReturn(cacheWith(
                sampleTest.getId(), List.of("invoices"), List.of(new ColumnRef(null, "amount"))));

        EvalCaseMergeCascadeDto result = service.computeImpact(CURRENT_MAIN_ID, UNIVERSE_ID,
                columnDeleteDiff("orders", "amount"));

        assertThat(result.isEmpty()).isTrue();
    }

    @Test
    @DisplayName("Semantic Column rename: 단일 테이블 Gold 가 한정자 없이 쓴 옛 이름도 영향 목록에 오른다")
    void columnRename_unqualifiedOldNameInSingleTableGold_listsTheTest() {
        SemanticTable model = SlTestFixtures.createTable(1L, CURRENT_MAIN_ID, "orders", "orders");
        when(tableRepository.findByVersionIdOrderByNameAsc(CURRENT_MAIN_ID)).thenReturn(List.of(model));
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(CURRENT_MAIN_ID)).thenReturn(List.of(sampleTest));
        // SELECT order_amount FROM orders
        when(cascadeService.buildEvalCaseReferenceCache(eq(CURRENT_MAIN_ID), any())).thenReturn(cacheWith(
                sampleTest.getId(), List.of("orders"), List.of(new ColumnRef(null, "order_amount"))));

        SlDiffResult diff = SlDiffResult.builder().entries(List.of(
                DiffEntry.builder()
                        .category(DiffCategory.COLUMN)
                        .name("orders.amount")
                        .entryKey("column:orders.amount")
                        .status(DiffStatus.MODIFIED)
                        .changes(List.of(fieldChange("name", "order_amount", "sales_amount")))
                        .build()
        )).build();

        EvalCaseMergeCascadeDto result = service.computeImpact(CURRENT_MAIN_ID, UNIVERSE_ID, diff);

        assertThat(result.getAffected()).hasSize(1);
        assertThat(result.getAffected().get(0).getReason()).contains("order_amount").contains("sales_amount");
    }

    // ===== 이 Branch 에서 고침 =====

    @Test
    @DisplayName("Branch 가 질문만 고친 Eval Case 는 고침으로 표시되지 않는다")
    void fixedInBranch_questionOnlyEdit_isNotFixed() {
        assertThat(fixedAfterDeletingAmount(evalCaseEntry(DiffStatus.MODIFIED,
                fieldChange("inputQuestion", "a", "b")))).isFalse();
    }

    @Test
    @DisplayName("Branch 가 지운 Eval Case 는 고침으로 표시된다")
    void fixedInBranch_deletedCase_isFixed() {
        assertThat(fixedAfterDeletingAmount(evalCaseEntry(DiffStatus.DELETED))).isTrue();
    }

    @Test
    @DisplayName("Branch 의 Gold 가 지워지는 Semantic Column 을 더는 쓰지 않으면 고침, 아직 쓰면 고침이 아니다")
    void fixedInBranch_goldEdit_dependsOnWhatTheNewGoldUses() {
        branchGold(List.of("orders"), new ColumnRef(null, "net_amount"));
        assertThat(fixedAfterDeletingAmount(goldEdit())).isTrue();

        branchGold(List.of("orders"), new ColumnRef(null, "amount"), new ColumnRef(null, "region"));
        assertThat(fixedAfterDeletingAmount(goldEdit())).isFalse();
    }

    @Test
    @DisplayName("Branch 의 Gold 가 같은 이름의 컬럼을 다른 테이블에서 읽으면 고침이다")
    void fixedInBranch_sameColumnNameReadFromAnotherTable_isFixed() {
        when(columnRepository.findByVersionIdOrderByNameAsc(CURRENT_MAIN_ID))
                .thenReturn(List.of(SlTestFixtures.createColumn(10L, 1L, "amount", "amount")));
        branchGold(List.of("payments"), new ColumnRef(null, "amount"));

        assertThat(fixedAfterDeletingAmount(goldEdit())).isTrue();
    }

    @Test
    @DisplayName("같은 merge 가 이름을 바꾼 테이블을 새 이름으로 불러도 지워지는 Semantic Column 을 쓰면 고침이 아니다")
    void fixedInBranch_deletedColumnUnderTheNewTableName_isNotFixed() {
        branchGold(List.of("customer_orders"), new ColumnRef("customer_orders", "amount"));

        assertThat(fixedAfterDeletingAmount(goldEdit(),
                singleTableRenameDiff("orders", "orders", "customer_orders").getEntries().get(0))).isFalse();
    }

    @Test
    @DisplayName("Branch 의 Gold 를 읽지 못하면 고침으로 표시하지 않는다")
    void fixedInBranch_unreadableGold_isNotFixed() {
        when(cascadeService.goldSqlReferences(eq(CURRENT_MAIN_ID), any())).thenReturn(Map.of());

        assertThat(fixedAfterDeletingAmount(goldEdit())).isFalse();
    }

    // ===== rename entry 가 섞여 있어도 delete 만 =====

    @Test
    @DisplayName("rename entry 가 섞여 있어도 delete 만 산출된다")
    void renameEntryAlongsideDelete_onlyDeleteCascades() {
        SemanticTable model = SlTestFixtures.createTable(1L, CURRENT_MAIN_ID, "orders_old", "orders");
        SemanticTable otherTable = SlTestFixtures.createTable(2L, CURRENT_MAIN_ID, "customers", "customers");
        when(tableRepository.findByVersionIdOrderByNameAsc(CURRENT_MAIN_ID))
                .thenReturn(List.of(model, otherTable));
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(CURRENT_MAIN_ID))
                .thenReturn(List.of(sampleTest));

        // sample test references both orders_old (rename target) AND customers (delete target)
        SlCascadeService.EvalCaseReferenceCache cache = cacheWith(sampleTest.getId(),
                List.of("orders_old", "customers"),
                List.of(new ColumnRef("orders_old", "amount"),
                        new ColumnRef("customers", "id")));
        when(cascadeService.buildEvalCaseReferenceCache(eq(CURRENT_MAIN_ID), any())).thenReturn(cache);

        SlDiffResult diff = SlDiffResult.builder().entries(List.of(
                DiffEntry.builder().category(DiffCategory.TABLE).name("orders")
                        .entryKey("table:orders").status(DiffStatus.MODIFIED)
                        .changes(List.of(fieldChange("name", "orders_old", "orders_new")))
                        .build(),
                DiffEntry.builder().category(DiffCategory.TABLE).name("customers")
                        .entryKey("table:customers").status(DiffStatus.DELETED)
                        .build()
        )).build();

        EvalCaseMergeCascadeDto result = service.computeImpact(CURRENT_MAIN_ID, UNIVERSE_ID, diff);

        assertThat(result.getAffected()).hasSize(1);
        assertThat(result.getAffected().get(0).getEvalCaseId()).isEqualTo(42);
        verify(textStoreService, never()).write(any(TextStoreEntityType.class), anyString(),
                eq("goldSql"), anyString());
    }

    // ===== helpers =====

    private static final String BRANCH_GOLD = "SELECT 1";

    /** main 의 Gold 가 {@code SELECT amount FROM orders} 인 Eval Case 하나 — merge 가 orders.amount 를 지운다. */
    private boolean fixedAfterDeletingAmount(DiffEntry... branchEntries) {
        EvalCase test = EvalCase.builder().id(42).displayNo(3).caseKey("k1").build();
        when(tableRepository.findByVersionIdOrderByNameAsc(CURRENT_MAIN_ID))
                .thenReturn(List.of(SlTestFixtures.createTable(1L, CURRENT_MAIN_ID, "orders", "orders")));
        when(evalCaseRepository.findByVersionIdOrderByIdAsc(CURRENT_MAIN_ID)).thenReturn(List.of(test));
        when(cascadeService.buildEvalCaseReferenceCache(eq(CURRENT_MAIN_ID), any())).thenReturn(cacheWith(
                42, List.of("orders"), List.of(new ColumnRef(null, "amount"))));
        List<DiffEntry> entries = new ArrayList<>(columnDeleteDiff("orders", "amount").getEntries());
        entries.addAll(List.of(branchEntries));

        EvalCaseMergeCascadeDto result = service.computeImpact(CURRENT_MAIN_ID, UNIVERSE_ID,
                SlDiffResult.builder().entries(entries).build());

        assertThat(result.getAffected()).hasSize(1);
        return result.getAffected().get(0).getFixedInBranch();
    }

    private void branchGold(List<String> tables, ColumnRef... columns) {
        when(cascadeService.goldSqlReferences(eq(CURRENT_MAIN_ID), any())).thenReturn(
                Map.of(BRANCH_GOLD, new ExprReferences(new HashSet<>(tables), List.of(columns))));
    }

    private static DiffEntry goldEdit() {
        return evalCaseEntry(DiffStatus.MODIFIED, fieldChange("goldSql", "SELECT amount FROM orders", BRANCH_GOLD));
    }

    private static DiffEntry evalCaseEntry(DiffStatus status, FieldChange... changes) {
        return DiffEntry.builder().category(DiffCategory.EVAL_CASE).name("q").entryKey("eval_case:k1")
                .status(status).changes(List.of(changes)).build();
    }

    private static SlDiffResult singleTableRenameDiff(String tableName, String oldName, String newName) {
        return SlDiffResult.builder().entries(List.of(
                DiffEntry.builder()
                        .category(DiffCategory.TABLE)
                        .name(tableName)
                        .entryKey("table:" + tableName)
                        .status(DiffStatus.MODIFIED)
                        .changes(List.of(fieldChange("name", oldName, newName)))
                        .build()
        )).build();
    }

    private static SlDiffResult columnDeleteDiff(String tableName, String column) {
        return SlDiffResult.builder().entries(List.of(
                DiffEntry.builder()
                        .category(DiffCategory.COLUMN)
                        .name(tableName + "." + column)
                        .entryKey("column:" + tableName + "." + column)
                        .status(DiffStatus.DELETED)
                        .build()
        )).build();
    }

    private static FieldChange fieldChange(String field, String oldVal, String newVal) {
        return FieldChange.builder().field(field).oldValue(oldVal).newValue(newVal).build();
    }

    private static SlCascadeService.EvalCaseReferenceCache cacheWith(Integer evalCaseId,
                                                                     List<String> tables,
                                                                     List<ColumnRef> columns) {
        Map<Integer, ExprReferences> map = new HashMap<>();
        ExprReferences refs = new ExprReferences(
                new HashSet<>(tables), new ArrayList<>(columns));
        map.put(evalCaseId, refs);
        return new SlCascadeService.EvalCaseReferenceCache(map);
    }
}
