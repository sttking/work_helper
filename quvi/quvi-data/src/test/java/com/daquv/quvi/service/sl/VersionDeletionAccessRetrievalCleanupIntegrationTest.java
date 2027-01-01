package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.RetrievalConfig;
import com.daquv.quvi.entity.AccessRuleEnforcement;
import com.daquv.quvi.entity.AccessRuleType;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.SemanticAccessRule;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.RetrievalConfigRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 모든 SL 데이터는 특정 versionId 에 속한다
 *          + 참조무결성·cascade 는 app 단일 소유. SemanticAccessRule·RetrievalConfig 는
 *          enforced DB FK 가 없는 version/model-scoped SL 데이터라, version 삭제 시 app 이 명시
 *          정리하지 않으면 orphan 된다.
 *
 * <p>test 프로파일 H2 는 FK 제약이 없어 FK-absent 배포를 모사한다 — 삭제 후 0 이면 app
 * 정리 코드(SlVersionDeletionService)가 지운 것이다. global config(versionId IS NULL)는 특정
 * version 에 묶이지 않으므로 보존돼야 한다.
 */
class VersionDeletionAccessRetrievalCleanupIntegrationTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionDeletionService versionDeletionService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticAccessRuleRepository accessRuleRepository;
    @Autowired private RetrievalConfigRepository retrievalConfigRepository;
    @PersistenceContext private EntityManager em;

    @Test
    void deleteVersion_cleansAccessAndVersionScopedRetrievalConfig_evenWithoutDbFk() {
        // given — 비-main branch version + 그 model 의 RLS + version-scoped RetrievalConfig + global config
        LayerVersion version = versionRepository.save(LayerVersion.builder()
                .universeId(universeIdFor(1))
                .version(1)
                .branchName("rls-cleanup-branch").status(LayerVersionStatus.ACTIVE)
                .build());
        Long vid = version.getVersionId();

        SemanticTable model = tableRepository.save(SemanticTable.builder()
                .versionId(vid).universeSourceId(universeSourceIdFor(1)).name("Orders").tableName("orders").build());
        Long tableId = model.getTableId();

        accessRuleRepository.save(SemanticAccessRule.builder()
                .tableId(tableId).versionId(vid)
                .ruleType(AccessRuleType.WHERE).enforcement(AccessRuleEnforcement.MANDATORY)
                .expression("tenant_id = :tenant").build());
        retrievalConfigRepository.save(RetrievalConfig.builder()
                .versionId(vid).domain("d1").configKey("topK").configValue(5.0).build());
        // global config (versionId NULL) — 특정 version 소유가 아니므로 보존 대상
        retrievalConfigRepository.save(RetrievalConfig.builder()
                .versionId(null).domain("d1").configKey("globalK").configValue(9.0).build());
        em.flush();

        assertThat(accessRuleRepository.findByVersionIdAndTableIdOrderByAccessRuleIdAsc(vid, tableId)).isNotEmpty();
        assertThat(retrievalConfigRepository.findByVersionIdAndDomain(vid, "d1")).isNotEmpty();

        // when — version 삭제 (app cascade)
        versionDeletionService.deleteVersion(vid);
        em.flush();
        em.clear();

        // then — 이 version 의 RLS·RetrievalConfig 는 사라지고 global config 는 남는다
        assertThat(accessRuleRepository.findByVersionIdAndTableIdOrderByAccessRuleIdAsc(vid, tableId))
                .as("version 삭제 시 RLS 는 app 이 명시 정리해야 한다 (DB FK 없음)").isEmpty();
        assertThat(retrievalConfigRepository.findByVersionIdAndDomain(vid, "d1"))
                .as("version-scoped RetrievalConfig 도 정리").isEmpty();
        assertThat(retrievalConfigRepository.findGlobalByDomain("d1"))
                .as("global config(versionId NULL) 은 보존돼야 한다").isNotEmpty();
    }
}
