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

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 모든 SL 데이터는 특정 versionId 에 속하며, RLS 도 model 단위
 *          version-scoped SL 데이터다. RLS 는 version 관리 대상이므로
 *          version 복사(branch fork / merge / partialMerge / revert 의 공통 경로인 copyVersionData)에서
 *          반드시 함께 복사돼야 한다 — 누락 시 merge 때마다 active main 의 RLS 가 소실된다 (audit C1).
 */
class VersionCopyAccessCopyIntegrationTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionDataCopyService dataCopyService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticAccessRuleRepository accessRuleRepository;
    @PersistenceContext private EntityManager em;

    @Test
    void copyVersionData_copiesAccess_withRemappedTableId() {
        // given — source version + model + Access Rule
        LayerVersion from = versionRepository.save(LayerVersion.builder()
                .universeId(universeIdFor(1))
                .version(1)
                .branchName("rls-copy-src").status(LayerVersionStatus.ACTIVE).build());
        LayerVersion to = versionRepository.save(LayerVersion.builder()
                .universeId(universeIdFor(1))
                .version(2)
                .branchName("rls-copy-dst").status(LayerVersionStatus.ACTIVE).build());

        SemanticTable srcTable = tableRepository.save(SemanticTable.builder()
                .versionId(from.getVersionId()).universeSourceId(universeSourceIdFor(1)).name("Orders").tableName("orders").build());
        accessRuleRepository.save(SemanticAccessRule.builder()
                .tableId(srcTable.getTableId()).versionId(from.getVersionId())
                .ruleType(AccessRuleType.WHERE).enforcement(AccessRuleEnforcement.MANDATORY)
                .expression("tenant_id = {{tenant}}").build());
        em.flush();

        // when — version 데이터 복사 (merge/fork 의 공통 경로)
        dataCopyService.copyVersionData(from.getVersionId(), to.getVersionId());
        em.flush();
        em.clear();

        // then — to-version 의 새 model 에 RLS 가 복사돼 있어야 한다 (tableId 가 새 model 로 리맵됨)
        List<SemanticTable> copiedTables = tableRepository.findByVersionIdOrderByNameAsc(to.getVersionId());
        assertThat(copiedTables).hasSize(1);
        Long newTableId = copiedTables.get(0).getTableId();

        List<SemanticAccessRule> copiedAccess = accessRuleRepository
                .findByVersionIdAndTableIdOrderByAccessRuleIdAsc(to.getVersionId(), newTableId);
        assertThat(copiedAccess)
                .as("copyVersionData 는 Access Rule 을 함께 복사해야 한다 (version 관리 대상, audit C1)")
                .hasSize(1);
        assertThat(copiedAccess.get(0).getVersionId()).isEqualTo(to.getVersionId());
        assertThat(copiedAccess.get(0).getExpression()).isEqualTo("tenant_id = {{tenant}}");
    }
}
