package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — <b>merge·rebase·restore 가 들여오는 semantic table 의 이름(논리·물리)은 대상 version 의 Expression·Join·Skill
 * 이름과 겹칠 수 없다.</b> 화면의 테이블 저장은 막는데 diff 반영이 안 막으면, Expression 을 먼저 들인 main 에는 같은 이름의 테이블이
 * 합쳐지고 반대 순서는 거절돼 결과가 merge 순서에 달린다.
 *
 * Rule: SL-I21
 */
@DisplayName("diff 가 들여오는 semantic table 이름은 대상 version 의 Expression 이름과 같을 수 없다")
class TableNameTakenOnMergeTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionDiffService diffService;
    @Autowired private SlVersionDiffApplyService applyService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticExpressionRepository expressionRepository;
    @PersistenceContext private EntityManager em;

    private LayerVersion version(int v, String branchName) {
        return versionRepository.save(LayerVersion.builder()
                .universeId(universeIdFor(1))
                .version(v).branchName(branchName)
                .status(LayerVersionStatus.ACTIVE).build());
    }

    private void table(Long versionId, String name, String tableName) {
        tableRepository.save(SemanticTable.builder()
                .versionId(versionId).universeSourceId(universeSourceIdFor(1))
                .name(name).tableName(tableName).build());
    }

    private void expression(Long versionId, String name) {
        expressionRepository.save(SemanticExpression.builder()
                .versionId(versionId).name(name).expr("1").build());
    }

    @Test
    @DisplayName("Branch 가 만든 테이블의 이름을 대상 version 의 Expression 이 이미 쓰면 거절한다 — 물리 이름은 대소문자를 접어 본다")
    void addedTable_sameNameAsTargetExpression_rejected() {
        LayerVersion base = version(1, "main");
        LayerVersion branch = version(2, "branch");
        LayerVersion target = version(3, "main-new");
        table(branch.getVersionId(), "sales", "TB_SALES");
        expression(target.getVersionId(), "tb_sales");
        em.flush();
        em.clear();

        SlDiffResult diff = diffService.diffVersions(base.getVersionId(), branch.getVersionId());

        assertThatThrownBy(() -> applyService.applyDiff(diff, target.getVersionId(), branch.getVersionId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("[[TB_SALES]]");
    }

    @Test
    @DisplayName("Branch 가 테이블 이름을 대상 version 의 Expression 이름으로 바꾸면 거절한다")
    void renamedTable_toTargetExpressionName_rejected() {
        LayerVersion base = version(1, "main");
        LayerVersion branch = version(2, "branch");
        LayerVersion target = version(3, "main-new");
        table(base.getVersionId(), "sales", "TB_SALES");
        table(branch.getVersionId(), "월매출", "TB_SALES");
        table(target.getVersionId(), "sales", "TB_SALES");
        expression(target.getVersionId(), "월매출");
        em.flush();
        em.clear();

        SlDiffResult diff = diffService.diffVersions(base.getVersionId(), branch.getVersionId());

        assertThatThrownBy(() -> applyService.applyDiff(diff, target.getVersionId(), branch.getVersionId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("[[월매출]]");
    }

    @Test
    @DisplayName("겹치지 않는 테이블은 그대로 들어오고, 이름을 바꾸지 않은 수정은 저장돼 있던 겹침에 막히지 않는다")
    void unrelatedOrUnrenamedTable_applied() {
        LayerVersion base = version(1, "main");
        LayerVersion branch = version(2, "branch");
        LayerVersion target = version(3, "main-new");
        table(base.getVersionId(), "월매출", "TB_SALES");
        table(branch.getVersionId(), "월매출", "TB_SALES");
        table(branch.getVersionId(), "orders", "TB_ORDERS");
        table(target.getVersionId(), "월매출", "TB_SALES");
        expression(target.getVersionId(), "월매출");
        em.flush();
        em.clear();

        SlDiffResult diff = diffService.diffVersions(base.getVersionId(), branch.getVersionId());

        assertThatCode(() -> applyService.applyDiff(diff, target.getVersionId(), branch.getVersionId()))
                .doesNotThrowAnyException();
        em.flush();
        em.clear();
        assertThat(tableRepository.findByVersionIdOrderByNameAsc(target.getVersionId()))
                .extracting(SemanticTable::getTableName).containsExactlyInAnyOrder("TB_SALES", "TB_ORDERS");
    }
}
