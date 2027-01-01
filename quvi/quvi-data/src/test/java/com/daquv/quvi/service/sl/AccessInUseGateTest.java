package com.daquv.quvi.service.sl;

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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — "이 범위가 행 권한을 쓰나" 는 <b>main version</b>이 답한다. 화면은 이 값 하나로
 * 권한 안내를 띄울지 정하므로, 답이 넓으면 규칙 없는 배포에 뜻 없는 경고가 상시로 남고 좁으면
 * 규칙이 걸린 배포에서 안내가 아예 안 뜬다.
 *
 * <p>Branch 를 세는지가 요점이다 — RLS 편집은 active main 직접 편집이 막혀 있어 <b>언제나 Branch 에서</b>
 * 시작한다(그 Branch 는 머지되기 전까지 아무 질의에도 안 걸린다). Branch 를 세면 규칙을 하나 쓰기
 * 시작한 순간부터, 실제로는 아무것도 좁혀지지 않는 배포에 안내가 뜬다.
 */
class AccessInUseGateTest extends BaseSlIntegrationTest {

    @Autowired private SemanticAccessRuleService accessService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticAccessRuleRepository accessRuleRepository;
    @PersistenceContext private EntityManager em;

    @Test
    void mainVersionWithARuleCountsAsInUse() {
        Long universeId = universeIdFor(1);
        LayerVersion main = saveVersion(universeId, LayerVersion.MAIN_BRANCH_NAME);
        addRule(main, "rls-gate-main");
        em.flush();

        assertThat(accessService.hasRulesInUniverse(universeId)).isTrue();
    }

    @Test
    void tablesWithoutAnyRuleAreNotInUse() {
        Long universeId = universeIdFor(2);
        LayerVersion main = saveVersion(universeId, LayerVersion.MAIN_BRANCH_NAME);
        tableRepository.save(SemanticTable.builder()
                .versionId(main.getVersionId()).universeSourceId(universeSourceIdFor(2))
                .name("NoRules").tableName("no_rules").build());
        em.flush();

        assertThat(accessService.hasRulesInUniverse(universeId)).isFalse();
    }

    @Test
    void aRuleThatLivesOnlyOnABranchIsNotInUseYet() {
        Long universeId = universeIdFor(7);
        saveVersion(universeId, LayerVersion.MAIN_BRANCH_NAME);
        LayerVersion branch = saveVersion(universeId, "rls-draft");
        addRule(branch, "rls-gate-branch");
        em.flush();

        assertThat(accessService.hasRulesInUniverse(universeId))
                .as("머지되기 전 규칙은 어떤 질의도 좁히지 않는다 — 그 사이에 안내가 뜨면 거짓말이다")
                .isFalse();
    }

    @Test
    void universeWithoutAMainVersionIsNotInUse() {
        assertThat(accessService.hasRulesInUniverse(universeIdFor(10))).isFalse();
        assertThat(accessService.hasRulesInUniverse(null)).isFalse();
    }

    private LayerVersion saveVersion(Long universeId, String branchName) {
        return versionRepository.save(LayerVersion.builder()
                .universeId(universeId)
                .version(1)
                .branchName(branchName)
                .status(LayerVersionStatus.ACTIVE)
                .createdBy("tester")
                .build());
    }

    private void addRule(LayerVersion version, String modelName) {
        SemanticTable model = tableRepository.save(SemanticTable.builder()
                .versionId(version.getVersionId())
                .universeSourceId(universeSourceIdFor(1))
                .name(modelName).tableName(modelName).build());
        accessRuleRepository.save(SemanticAccessRule.builder()
                .tableId(model.getTableId()).versionId(version.getVersionId())
                .ruleType(AccessRuleType.WHERE).enforcement(AccessRuleEnforcement.MANDATORY)
                .expression("dept_no = {{dept}}").build());
    }
}
