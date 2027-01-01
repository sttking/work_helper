package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.AccessRuleEnforcement;
import com.daquv.quvi.entity.AccessRuleType;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.SemanticAccessRule;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-07-18 발견: branch 에서 편집한 RLS 가 merge 에서 <b>조용히 소실</b>되고
 *          PR/diff 리뷰에도 안 보이던 결함. merge 는 현재 main 을 copy 한 뒤 diff 만 적용하는데
 *          {@code DiffCategory} 에 RLS 가 없어 branch 변경이 반영될 자리가 없었다. RLS 편집은 active
 *          main 이 금지돼 branch 경로뿐이므로, 결과적으로 RLS 를 바꿀 방법이 아예 없었다(Access Rule
 *          약화·삭제가 리뷰에도 안 보임).
 *
 * Rule: SV-I14
 */
class AccessVersionDiffMergeIntegrationTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionDiffService diffService;
    @Autowired private SlVersionDiffApplyService applyService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticAccessRuleRepository accessRuleRepository;
    @PersistenceContext private EntityManager em;

    private LayerVersion version(int v, String branchName) {
        return versionRepository.save(LayerVersion.builder()
                .universeId(universeIdFor(1))
                .version(v).branchName(branchName)
                .status(LayerVersionStatus.ACTIVE).build());
    }

    private SemanticTable model(Long versionId) {
        return tableRepository.save(SemanticTable.builder()
                .versionId(versionId).universeSourceId(universeSourceIdFor(1)).name("Orders").tableName("orders").build());
    }

    private void rule(SemanticTable m, String expression) {
        accessRuleRepository.save(SemanticAccessRule.builder()
                .tableId(m.getTableId()).versionId(m.getVersionId())
                .ruleType(AccessRuleType.WHERE).enforcement(AccessRuleEnforcement.MANDATORY)
                .expression(expression).build());
    }

    @Test
    void branchAccessEdit_isVisibleInDiff_andSurvivesMergeApply() {
        // given — main 은 옛 규칙, branch 에서 규칙을 강화(편집)
        LayerVersion main = version(1, "main-src");
        LayerVersion branch = version(2, "branch");
        LayerVersion newMain = version(3, "main-new");

        rule(model(main.getVersionId()), "tenant_id = {{tenant}}");
        rule(model(branch.getVersionId()), "tenant_id = {{tenant}} AND deleted = 0");
        // newMain = merge 가 현재 main 을 copy 해 만든 상태 재현 (옛 규칙을 그대로 들고 있다)
        rule(model(newMain.getVersionId()), "tenant_id = {{tenant}}");
        em.flush();
        em.clear();

        // when — diff(main → branch)
        SlDiffResult diff = diffService.diffVersions(main.getVersionId(), branch.getVersionId());

        // then — RLS 변경이 리뷰 표면에 보여야 한다
        List<DiffEntry> accessEntries = diff.getEntries().stream()
                .filter(e -> e.getCategory() == DiffCategory.ACCESS_RULE)
                .toList();
        assertThat(accessEntries)
                .as("RLS 변경은 diff 에 노출돼야 한다 — 안 그러면 리뷰어가 Access Rule 약화를 볼 수 없다")
                .hasSize(1);
        assertThat(accessEntries.get(0).getName())
                .as("RLS snapshot 의 identity 는 model 의 tableName")
                .isEqualTo("orders");
        assertThat(accessEntries.get(0).getEntryKey())
                .as("entryKey 는 '<category>:<소스>:<name>' — 소스 둘의 동명 테이블이 한 키로 뭉치면 안 된다")
                .isEqualTo("rls:" + universeSourceIdFor(1) + ":orders");

        // when — merge 와 동일하게 branch diff 를 새 main 에 적용 (source = branch)
        applyService.applyDiff(
                SlDiffResult.builder().summary(diff.getSummary()).entries(accessEntries).build(),
                newMain.getVersionId(), branch.getVersionId());
        em.flush();
        em.clear();

        // then — 새 main 의 RLS 가 branch 편집본으로 대체돼야 한다 (소실 금지)
        Long newMainTableId = tableRepository
                .findAllByVersionIdAndTableNameIgnoreCase(newMain.getVersionId(), "orders")
                .get(0).getTableId();
        List<SemanticAccessRule> merged = accessRuleRepository
                .findByVersionIdAndTableIdOrderByAccessRuleIdAsc(newMain.getVersionId(), newMainTableId);
        assertThat(merged)
                .as("branch 의 RLS 편집이 merge 후 새 main 에 남아야 한다")
                .hasSize(1);
        assertThat(merged.get(0).getExpression())
                .isEqualTo("tenant_id = {{tenant}} AND deleted = 0");
        assertThat(merged.get(0).getVersionId())
                .as("복사본은 대상 version 에 귀속돼야 한다")
                .isEqualTo(newMain.getVersionId());

        // and — diff → apply → re-diff 가 비어야 한다. DiffApplySymmetryTest 가 다른 카테고리에 거는
        // 계약을 RLS 에도 적용한다(그 테스트는 element/join 만 다뤄 RLS 를 커버하지 않는다). 규칙 복사가
        // rls_id ASC 순서를 보존하지 않으면 직렬화가 달라져 여기서 잔여 diff 로 잡힌다.
        SlDiffResult residual = diffService.diffVersions(newMain.getVersionId(), branch.getVersionId());
        assertThat(residual.getEntries().stream()
                .filter(e -> e.getCategory() == DiffCategory.ACCESS_RULE)
                .toList())
                .as("apply 후 RLS 잔여 diff 가 없어야 한다 (순서 보존 포함)")
                .isEmpty();
    }
}
