package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.PrSelectionMatcher;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: invariant — semantic model 의 물리 identity 는 {@code (소스, tableName)} 이고, version diff 는
 * 그 둘을 모두 나른다. 소스가 여럿인 Universe 에서는 같은 물리 테이블 이름이 소스마다 있을 수 있어,
 * tableName 하나로 항목을 짚으면 둘 중 하나가 diff 에서 사라지고 그 변경이 merge 에서 조용히 유실된다.
 *
 * <p>표시 이름은 한정하지 않는다 — {@code DiffEntry.name} 은 EvalCase cascade 가 물리 테이블명·컬럼명으로
 * 읽어 gold SQL 을 재작성하는 값이라 형식이 계약이다. 소스는 별도 필드로 간다.
 *
 * <p>diff 가 싣고 온 소스가 대상 version 의 Universe 것이 아니면 그 Semantic Table 을 만들지 않는다 — 그 Universe 가 묶지 않은
 * 소스를 가리키는 Semantic Table 은 생길 수 없다(SL-I6, SL-I7).
 *
 * Rule: SL-C3, SL-I7, SV-I12
 */
class MultiSourceTableDiffIdentityTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionDiffService diffService;
    @Autowired private SlVersionDiffApplyService applyService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private UniverseSourceRepository universeSourceRepository;
    @PersistenceContext private EntityManager em;

    private static final String TABLE = "orders";

    /** 소스 둘을 든 Universe — 두 번째 binding 을 첫 소스와 같은 Universe 에 매단다. */
    private Long secondSourceInSameUniverse() {
        return universeSourceRepository.save(UniverseSource.builder()
                .universeId(universeIdFor(1))
                .sourceKind(UniverseSourceKind.DB)
                .sourceId(880102L)
                .build()).getUniverseSourceId();
    }

    private LayerVersion version(int v, String branchName) {
        return versionRepository.save(LayerVersion.builder()
                .universeId(universeIdFor(1))
                .version(v).branchName(branchName)
                .status(LayerVersionStatus.ACTIVE).build());
    }

    private void model(Long versionId, Long sourceId, String name, String description) {
        tableRepository.save(SemanticTable.builder()
                .versionId(versionId).universeSourceId(sourceId)
                .name(name).tableName(TABLE).description(description).build());
    }

    @Test
    void sameTableNameInTwoSources_bothSurviveTheDiff() {
        Long sourceA = universeSourceIdFor(1);
        Long sourceB = secondSourceInSameUniverse();
        LayerVersion base = version(1, "main");
        LayerVersion branch = version(2, "branch");
        model(branch.getVersionId(), sourceA, "sales_orders", "매출 주문");
        model(branch.getVersionId(), sourceB, "hr_orders", "인사 발령");
        em.flush();
        em.clear();

        List<DiffEntry> models = tableEntries(
                diffService.diffVersions(base.getVersionId(), branch.getVersionId()));

        assertThat(models)
                .as("소스마다 별개 항목이어야 한다 — 하나로 뭉치면 나머지 하나의 변경이 merge 에서 사라진다")
                .hasSize(2)
                .extracting(DiffEntry::getName, DiffEntry::getSourceId)
                .containsExactlyInAnyOrder(tuple(TABLE, sourceA), tuple(TABLE, sourceB));
    }

    @Test
    void addedTableWhoseSourceIsNotTheTargetUniversesIsRefused() {
        Long foreign = universeSourceRepository.save(UniverseSource.builder()
                .universeId(universeIdFor(2))
                .sourceKind(UniverseSourceKind.DB)
                .sourceId(880199L)
                .build()).getUniverseSourceId();
        LayerVersion base = version(1, "main");
        LayerVersion branch = version(2, "branch");
        LayerVersion target = version(3, "main-new");
        model(branch.getVersionId(), foreign, "other_orders", "다른 Universe 의 소스");
        em.flush();
        em.clear();

        SlDiffResult diff = diffService.diffVersions(base.getVersionId(), branch.getVersionId());

        assertThatThrownBy(() -> applyService.applyDiff(
                SlDiffResult.builder().summary(diff.getSummary()).entries(tableEntries(diff)).build(),
                target.getVersionId(), branch.getVersionId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Universe");
    }

    @Test
    void addedTableLandsInTheSourceTheDiffCarried() {
        Long sourceA = universeSourceIdFor(1);
        Long sourceB = secondSourceInSameUniverse();
        LayerVersion base = version(1, "main");
        LayerVersion branch = version(2, "branch");
        LayerVersion target = version(3, "main-new");
        model(branch.getVersionId(), sourceA, "sales_orders", "매출 주문");
        model(branch.getVersionId(), sourceB, "hr_orders", "인사 발령");
        em.flush();
        em.clear();

        SlDiffResult diff = diffService.diffVersions(base.getVersionId(), branch.getVersionId());
        applyService.applyDiff(
                SlDiffResult.builder().summary(diff.getSummary()).entries(tableEntries(diff)).build(),
                target.getVersionId(), branch.getVersionId());
        em.flush();
        em.clear();

        assertThat(tableRepository.findByVersionIdOrderByNameAsc(target.getVersionId()))
                .as("어느 소스의 테이블인지가 그대로 옮겨져야 한다 — 유도로 채우면 두 소스 중 하나로 쏠린다")
                .extracting(SemanticTable::getUniverseSourceId, SemanticTable::getName)
                .containsExactlyInAnyOrder(tuple(sourceA, "sales_orders"), tuple(sourceB, "hr_orders"));
    }

    @Test
    void displayNameStaysUnqualifiedButSelectionKeyDoesNot() {
        Long sourceA = universeSourceIdFor(1);
        LayerVersion base = version(1, "main");
        LayerVersion branch = version(2, "branch");
        model(branch.getVersionId(), sourceA, "sales_orders", "매출 주문");
        em.flush();
        em.clear();

        DiffEntry entry = tableEntries(
                diffService.diffVersions(base.getVersionId(), branch.getVersionId())).get(0);

        assertThat(entry.getName())
                .as("Eval Case cascade 가 이 값을 물리 테이블명으로 읽어 gold SQL 을 재작성한다")
                .isEqualTo(TABLE);
        assertThat(entry.getEntryKey())
                .as("선택 키는 소스까지가 identity — 이름만이면 소스 둘의 동명 테이블을 함께 집는다")
                .isEqualTo("table:" + sourceA + ":" + TABLE);
    }

    @Test
    void sourceLessSelectionKeyPicksNeitherSameNamedTable() {
        Long sourceA = universeSourceIdFor(1);
        Long sourceB = secondSourceInSameUniverse();
        LayerVersion base = version(1, "main");
        LayerVersion branch = version(2, "branch");
        model(branch.getVersionId(), sourceA, "sales_orders", "매출 주문");
        model(branch.getVersionId(), sourceB, "hr_orders", "인사 발령");
        em.flush();
        em.clear();

        List<String> keys = tableEntries(diffService.diffVersions(base.getVersionId(), branch.getVersionId()))
                .stream().map(DiffEntry::getEntryKey).toList();

        assertThat(PrSelectionMatcher.ofPlainKeys(List.of("table:" + TABLE)).selectedAmong(keys))
                .as("소스 없는 키를 같은 이름의 모든 소스 항목으로 넓히면 하나를 고른 merge 가 둘 다 들인다")
                .isEmpty();
        assertThat(PrSelectionMatcher.ofPlainKeys(List.of("table:" + sourceA + ":" + TABLE)).selectedAmong(keys))
                .containsExactly("table:" + sourceA + ":" + TABLE);
    }

    private List<DiffEntry> tableEntries(SlDiffResult diff) {
        return diff.getEntries().stream()
                .filter(e -> e.getCategory() == DiffCategory.TABLE)
                .filter(e -> e.getStatus() == DiffStatus.ADDED)
                .toList();
    }
}
