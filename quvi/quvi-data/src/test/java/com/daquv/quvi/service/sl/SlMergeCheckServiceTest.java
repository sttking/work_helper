package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlMergeCheckService;
import com.daquv.quvi.dto.sl.ConflictCheckResult;
import com.daquv.quvi.dto.sl.ConflictCheckResult.ConflictEntry;
import com.daquv.quvi.dto.sl.ConflictCheckResult.FieldConflict;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.dto.sl.SlDiffResult.FieldChange;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.PrSelectedEntryRepository;
import com.daquv.quvi.service.sl.spec.ApplyMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — `SlMergeCheckService.expandWithDependencies` 의 cascade 규칙. 사용자가
 *          merge UI 에서 일부 entry 만 선택해도 *의존성 있는 entries 를 자동 포함* 시켜
 *          dangling reference 가 절대 안 생기게 한다.
 *            (1) ADDED element 선택 → 그 element 의 parent ADDED model 자동 cascade (element
 *                만 merge 하고 model 빠지면 orphan)
 *            (2) DELETED model 선택 → 같은 model 의 DELETED element cascade
 *                (다른 model 의 element 는 cascade 안 함 — `products.name` 보존). 그 model 을 끝점으로 든
 *                DELETED join 은 expr 로 끝점을 읽어 데려오고, 그것은 {@code SlMergeDependencyExpansionTest} 가 잠근다
 *            (2-b) **ADDED model 의 자식 cascade 는 `ApplyMode.RESTORE` 에서만** — 되돌리기의
 *                역방향 diff 에서 ADDED model 은 "신규 추가"가 아니라 cascading delete 의 취소라
 *                자식이 함께 와야 하고, 전진 적용(merge)에서는 어느 컬럼을 올릴지가 선택 사항이라
 *                확장하면 PR merge 의 "고정된 선택에 없던 항목을 더할 수 없다"가 깨진다.
 *            (3) ADDED join 선택 → 양쪽 ADDED model cascade (join 만 merge 시 endpoint 없음) — 소스로
 *                한정된 실제 키 위에서의 확장은 {@code SlMergeDependencyExpansionTest} 가 잠근다
 *            (4) prompt / tool 같은 독립 entity 는 cascade 0 — model/element/join 자동 포함하지
 *                않음 (의도된 비대칭: prompt 는 model graph 와 독립)
 *            (5) Universe 소유 custom context 의 DELETED 항목 선택 → 그 이름의 DELETED 배선 항목(대상 agent·실릴
 *                node)도 함께. Branch 에서 새로 만든 항목의 취소(역방향 diff 의 DELETED)와 삭제의 부분 merge 가 이
 *                꼴이라, 빠지면 없는 항목의 배선이 Branch 나 main 에 남는다
 *          cascade 규칙 깨지면 merge 후 orphan FK / NPE / SL graph 무결성 오염.
 *
 *          그리고 conflict gate 의 한 갈래: main 과 Branch 가 같은 identity 의 항목을 각각 새로 만들었고 값이 다르면
 *          conflict 이고(값이 다른 field 마다 고를 수 있게 싣는다), 값까지 같으면 conflict 가 아니다. 이것이 빠지면
 *          merge 의 ADDED 적용이 이미 선 행을 건너뛰어 Branch 의 값이 말없이 사라진다.
 *
 * Rule: SV-A11, SV-C5, SV-C12, ACC-C10
 */
@ExtendWith(MockitoExtension.class)
class SlMergeCheckServiceTest {

    private static final Long FROM_VERSION_ID = 2L;
    private static final Long VERSION_ID = 1L;

    @Mock private LayerVersionRepository versionRepository;
    @Mock private PrSelectedEntryRepository prSelectedEntryRepository;
    @Mock private SlVersionDiffService diffService;
    @Mock private SemanticTablePhysicalTables physicalTables;

    @Mock
    private VersionSettingService versionSettingService;

    @InjectMocks
    private SlMergeCheckService service;

    // ========== expandWithDependencies ==========

    @Test
    @DisplayName("ADDED element 선택 시 ADDED model이 cascade 포함된다")
    void expandWithDependencies_addedColumn_cascadesTable() {
        List<SlDiffResult.DiffEntry> entries = List.of(
                SlDiffResult.DiffEntry.builder().category(DiffCategory.TABLE).name("inventory").status(DiffStatus.ADDED).build(),
                SlDiffResult.DiffEntry.builder().category(DiffCategory.COLUMN).name("inventory.col1").status(DiffStatus.ADDED).build(),
                SlDiffResult.DiffEntry.builder().category(DiffCategory.PROMPT).name("p1").status(DiffStatus.ADDED).build()
        );
        Set<String> selected = new HashSet<>(Set.of("column:inventory.col1"));

        Set<String> expanded = service.expandWithDependencies(selected, entries, FROM_VERSION_ID, VERSION_ID);

        assertThat(expanded).containsExactlyInAnyOrder("column:inventory.col1", "table:inventory");
    }

    @Test
    @DisplayName("DELETED model 선택 시 하위 element가 cascade 포함된다")
    void expandWithDependencies_deletedTable_cascadesColumns() {
        List<SlDiffResult.DiffEntry> entries = List.of(
                SlDiffResult.DiffEntry.builder().category(DiffCategory.TABLE).name("orders").status(DiffStatus.DELETED).build(),
                SlDiffResult.DiffEntry.builder().category(DiffCategory.COLUMN).name("orders.amount").status(DiffStatus.DELETED).build(),
                SlDiffResult.DiffEntry.builder().category(DiffCategory.COLUMN).name("orders.date").status(DiffStatus.DELETED).build(),
                SlDiffResult.DiffEntry.builder().category(DiffCategory.COLUMN).name("products.name").status(DiffStatus.MODIFIED).build()
        );
        Set<String> selected = new HashSet<>(Set.of("table:orders"));

        Set<String> expanded = service.expandWithDependencies(selected, entries, FROM_VERSION_ID, VERSION_ID);

        assertThat(expanded).containsExactlyInAnyOrder(
                "table:orders", "column:orders.amount", "column:orders.date"
        );
        assertThat(expanded).doesNotContain("column:products.name");
    }

    @Test
    @DisplayName("RESTORE 에서만 ADDED model 이 하위 element·RLS 를 cascade 한다 (MERGE 는 그대로)")
    void expandWithDependencies_addedTable_cascadesChildrenOnlyInRestore() {
        // 되돌리기의 역방향 diff 형상: branch 가 지운 model 과 그 자식이 전부 ADDED 로 보인다.
        // join 은 두 model 사이의 것이라 확장 대상이 아니다 — 끌어오면 ADDED join 규칙과 연쇄해
        // 사용자가 고르지 않은 반대편 model 까지 되살아난다.
        List<SlDiffResult.DiffEntry> entries = List.of(
                SlDiffResult.DiffEntry.builder().category(DiffCategory.TABLE).name("orders").status(DiffStatus.ADDED).build(),
                SlDiffResult.DiffEntry.builder().category(DiffCategory.COLUMN).name("orders.amount").status(DiffStatus.ADDED).build(),
                SlDiffResult.DiffEntry.builder().category(DiffCategory.ACCESS_RULE).name("orders").status(DiffStatus.ADDED).build(),
                SlDiffResult.DiffEntry.builder().category(DiffCategory.JOIN).name("orders -> products").status(DiffStatus.ADDED).build(),
                SlDiffResult.DiffEntry.builder().category(DiffCategory.COLUMN).name("products.name").status(DiffStatus.ADDED).build()
        );

        Set<String> restored = service.expandWithDependencies(
                new HashSet<>(Set.of("table:orders")), entries, FROM_VERSION_ID, VERSION_ID, ApplyMode.RESTORE);
        assertThat(restored).containsExactlyInAnyOrder(
                "table:orders", "column:orders.amount", "rls:orders");
        assertThat(restored).doesNotContain("join:orders -> products", "column:products.name");

        // 전진 적용에서는 확장하지 않는다 — ADDED model 은 진짜 신규 model 이고 어느 컬럼을 함께 올릴지는
        // 선택 사항이다. 무조건 넣으면 PR merge 의 "고정된 선택에 없던 항목을 더할 수 없다"가 깨진다.
        Set<String> merged = service.expandWithDependencies(
                new HashSet<>(Set.of("table:orders")), entries, FROM_VERSION_ID, VERSION_ID, ApplyMode.MERGE);
        assertThat(merged).containsExactly("table:orders");
    }

    @Test
    @DisplayName("RESTORE 에서도 확장은 부모→자식 한 방향 — ADDED element 는 model 만 끌어온다")
    void expandWithDependencies_restore_addedColumn_doesNotPullSiblings() {
        List<SlDiffResult.DiffEntry> entries = List.of(
                SlDiffResult.DiffEntry.builder().category(DiffCategory.TABLE).name("orders").status(DiffStatus.MODIFIED).build(),
                SlDiffResult.DiffEntry.builder().category(DiffCategory.COLUMN).name("orders.amount").status(DiffStatus.ADDED).build(),
                SlDiffResult.DiffEntry.builder().category(DiffCategory.COLUMN).name("orders.date").status(DiffStatus.ADDED).build()
        );

        Set<String> restored = service.expandWithDependencies(
                new HashSet<>(Set.of("column:orders.amount")), entries, FROM_VERSION_ID, VERSION_ID, ApplyMode.RESTORE);

        // model 이 ADDED 가 아니므로 끌려오지 않고, 형제 element 도 끌려오지 않는다.
        assertThat(restored).containsExactly("column:orders.amount");
    }

    @Test
    @DisplayName("독립 항목(prompt, tool 등)은 cascade가 발생하지 않는다")
    void expandWithDependencies_independentItems_noCascade() {
        List<SlDiffResult.DiffEntry> entries = List.of(
                SlDiffResult.DiffEntry.builder().category(DiffCategory.PROMPT).name("p1").status(DiffStatus.ADDED).build(),
                SlDiffResult.DiffEntry.builder().category(DiffCategory.TOOL).name("t1").status(DiffStatus.MODIFIED).build(),
                SlDiffResult.DiffEntry.builder().category(DiffCategory.TABLE).name("orders").status(DiffStatus.ADDED).build()
        );
        Set<String> selected = new HashSet<>(Set.of("prompt:p1", "tool:t1"));

        Set<String> expanded = service.expandWithDependencies(selected, entries, FROM_VERSION_ID, VERSION_ID);

        assertThat(expanded).containsExactlyInAnyOrder("prompt:p1", "tool:t1");
    }

    @Test
    @DisplayName("custom context 의 DELETED 항목은 그 이름의 DELETED 배선 항목을 함께 끌어온다 — 취소와 부분 merge 모두")
    void expandWithDependencies_deletedCustomContext_pullsItsDeletedWiring() {
        List<SlDiffResult.DiffEntry> entries = List.of(
                SlDiffResult.DiffEntry.builder().category(DiffCategory.CUSTOM_CONTEXT).name("합계행")
                        .entryKey("customContext:합계행").status(DiffStatus.DELETED).build(),
                wiring("customContexts", "합계행", DiffStatus.DELETED),
                wiring("customContextNodes", "합계행", DiffStatus.DELETED),
                wiring("customContexts", "다른항목", DiffStatus.DELETED));

        for (ApplyMode mode : ApplyMode.values()) {
            Set<String> expanded = service.expandWithDependencies(
                    new HashSet<>(Set.of("customContext:합계행")), entries, FROM_VERSION_ID, VERSION_ID, mode);

            assertThat(expanded).as(mode.name()).containsExactlyInAnyOrder("customContext:합계행",
                    "agent:customContexts:합계행", "agent:customContextNodes:합계행");
        }
    }

    @Test
    @DisplayName("대소문자만 다른 이름으로 다시 만든 항목의 배선은 지운 항목이 끌어오지 않는다")
    void expandWithDependencies_deletedCustomContext_leavesASurvivingNamesWiring() {
        List<SlDiffResult.DiffEntry> entries = List.of(
                SlDiffResult.DiffEntry.builder().category(DiffCategory.CUSTOM_CONTEXT).name("Memo")
                        .entryKey("customContext:Memo").status(DiffStatus.DELETED).build(),
                SlDiffResult.DiffEntry.builder().category(DiffCategory.CUSTOM_CONTEXT).name("memo")
                        .entryKey("customContext:memo").status(DiffStatus.ADDED).build(),
                wiring("customContexts", "memo", DiffStatus.MODIFIED));

        Set<String> expanded = service.expandWithDependencies(
                new HashSet<>(Set.of("customContext:Memo")), entries, FROM_VERSION_ID, VERSION_ID);

        assertThat(expanded).containsExactly("customContext:Memo");
    }

    private static DiffEntry wiring(String kind, String name, DiffStatus status) {
        return DiffEntry.builder().category(DiffCategory.AGENT).name(name).description(kind)
                .entryKey("agent:" + kind + ":" + name.toLowerCase(Locale.ROOT))
                .status(status).build();
    }

    // ========== conflict gate: 양쪽이 각각 새로 만든 항목 ==========

    private static final Long BASE_ID = 100L;
    private static final Long MAIN_ID = 200L;
    private static final Long BRANCH_ID = 300L;

    @Test
    @DisplayName("같은 identity 를 main 과 Branch 가 각각 새로 만들고 값이 다르면 conflict — 다른 field 만 고를 거리로 싣는다")
    void bothAdded_differentValues_isAConflictOnTheDifferingFields() {
        DiffEntry onMain = added(DiffCategory.CODE_MAPPING, "card_cd",
                change("description", "main 설명"), change("schedule", "0 0 * * *"));
        DiffEntry onBranch = added(DiffCategory.CODE_MAPPING, "card_cd",
                change("description", "Branch 설명"), change("schedule", "0 0 * * *"),
                change("manualValues", "국민 → 004"));

        ConflictCheckResult result = check(onMain, onBranch);

        assertThat(result.isHasConflicts()).isTrue();
        ConflictEntry conflict = result.getConflicts().get(0);
        assertThat(conflict.getEntryKey()).isEqualTo(onBranch.getEntryKey());
        assertThat(conflict.getBothAdded()).isTrue();
        assertThat(conflict.getConflictingFields()).containsExactlyInAnyOrder("description", "manualValues");
        assertThat(conflict.getFieldConflicts())
                .extracting(FieldConflict::getField, FieldConflict::getBaseValue,
                        FieldConflict::getMainValue, FieldConflict::getBranchValue)
                .containsExactlyInAnyOrder(
                        tuple("description", null, "main 설명", "Branch 설명"),
                        tuple("manualValues", null, null, "국민 → 004"));
    }

    @Test
    @DisplayName("양쪽이 같은 값으로 각각 새로 만들었으면 conflict 가 아니다")
    void bothAdded_sameValues_isNotAConflict() {
        DiffEntry onMain = added(DiffCategory.EXPRESSION, "SUM(t.amt)", change("description", "합계"));
        DiffEntry onBranch = added(DiffCategory.EXPRESSION, "SUM(t.amt)", change("description", "합계"));

        assertThat(check(onMain, onBranch).isHasConflicts()).isFalse();
    }

    @Test
    @DisplayName("custom context 의 priority 처럼 행을 세우는 데만 쓰는 값은 갈라도 conflict 가 아니다")
    void bothAdded_rowBuildOnlyFieldsDoNotConflict() {
        DiffEntry onMain = added(DiffCategory.CUSTOM_CONTEXT, "memo",
                change("body", "본문"), change("priority", "1"));
        DiffEntry onBranch = added(DiffCategory.CUSTOM_CONTEXT, "memo",
                change("body", "본문"), change("priority", "7"));

        assertThat(check(onMain, onBranch).isHasConflicts()).isFalse();
    }

    @Test
    @DisplayName("같은 이름의 custom context 를 다른 kind 로 각각 만들면 kind 를 고르게 하고, 적용 조건은 따로 묻지 않는다")
    void bothAdded_differentKinds_offersTheKindButNotTheCondition() {
        DiffEntry onMain = added(DiffCategory.CUSTOM_CONTEXT, "memo",
                change("body", "본문"), change("when", "합계를 물을 때"), change("kind", "SKILL"));
        DiffEntry onBranch = added(DiffCategory.CUSTOM_CONTEXT, "memo",
                change("body", "본문"), change("kind", "MEMORY"));

        assertThat(check(onMain, onBranch).getConflicts()).singleElement()
                .satisfies(c -> assertThat(c.getFieldConflicts())
                        .extracting(FieldConflict::getField, FieldConflict::getMainValue, FieldConflict::getBranchValue)
                        .containsExactly(tuple("kind", "SKILL", "MEMORY")));
    }

    private ConflictCheckResult check(DiffEntry onMain, DiffEntry onBranch) {
        LayerVersion branch = LayerVersion.builder().sourceVersionId(BASE_ID).build();
        ReflectionTestUtils.setField(branch, "versionId", BRANCH_ID);
        LayerVersion main = LayerVersion.builder().build();
        ReflectionTestUtils.setField(main, "versionId", MAIN_ID);
        when(versionRepository.existsById(BASE_ID)).thenReturn(true);
        when(diffService.diffVersions(BASE_ID, BRANCH_ID)).thenReturn(diffOf(onBranch));
        when(diffService.diffVersions(BASE_ID, MAIN_ID)).thenReturn(diffOf(onMain));
        return service.doCheckConflicts(branch, main);
    }

    private static SlDiffResult diffOf(DiffEntry entry) {
        return SlDiffResult.builder().entries(List.of(entry)).build();
    }

    private static DiffEntry added(DiffCategory category, String name, FieldChange... changes) {
        return DiffEntry.builder().category(category).name(name)
                .entryKey(category.getValue() + ":" + name)
                .status(DiffStatus.ADDED).changes(List.of(changes)).build();
    }

    private static FieldChange change(String field, String newValue) {
        return FieldChange.builder().field(field).newValue(newValue).build();
    }
}
