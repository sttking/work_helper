package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.RetrievalConfig;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.RetrievalConfigRepository;
import com.daquv.quvi.service.sl.retrieval.RetrievalConfigKeys;
import com.daquv.quvi.service.sl.retrieval.RetrievalConfigService;
import com.daquv.quvi.service.sl.retrieval.RetrievalDomain;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: incident — 2026-08-06: auto-tune 으로 반영한 retrieval 가중치가 merge 한 번에 전부
 *          사라졌다. merge 는 새 main version 을 만들고 copyVersionData 로 이전 main 을 복사하는데
 *          그 복사 목록에 version-scoped RetrievalConfig 가 빠져 있어, 새 main 이 global/코드
 *          default 로 회귀했다. 사라지는 값이 언제나 운영 중인 main 의 것인 데다 에러도 로그도 없어
 *          운영자에게는 "튜닝이 원래 효과가 없었다"로 보인다.
 *
 * Rule: SLR-C13
 */
class VersionCopyRetrievalConfigIntegrationTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionDataCopyService dataCopyService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private RetrievalConfigRepository retrievalConfigRepository;
    @Autowired private RetrievalConfigService retrievalConfigService;
    @PersistenceContext private EntityManager em;

    @Test
    void copyVersionData_carriesTunedWeightsToNewVersion() {
        LayerVersion from = newVersion(1, "rc-copy-src");
        LayerVersion to = newVersion(2, "rc-copy-dst");

        saveOverride(from.getVersionId(), RetrievalDomain.EXPRESSION,
                RetrievalConfigKeys.WEIGHT_BM25, 2.5);
        saveOverride(from.getVersionId(), RetrievalDomain.TABLE,
                RetrievalConfigKeys.WEIGHT_PAIRWISE_SUM, 0.75);
        em.flush();

        dataCopyService.copyVersionData(from.getVersionId(), to.getVersionId());
        em.flush();
        em.clear();

        assertThat(retrievalConfigRepository.findByVersionId(to.getVersionId()))
                .as("두 domain 모두 옮겨져야 한다 — 한쪽만 카피하면 merge 후 expression 과 model 이 "
                        + "서로 다른 세대의 가중치로 돈다")
                .extracting(RetrievalConfig::getDomain, RetrievalConfig::getConfigKey,
                        RetrievalConfig::getConfigValue)
                .containsExactlyInAnyOrder(
                        tuple(RetrievalDomain.EXPRESSION.value(), RetrievalConfigKeys.WEIGHT_BM25, 2.5),
                        tuple(RetrievalDomain.TABLE.value(),
                                RetrievalConfigKeys.WEIGHT_PAIRWISE_SUM, 0.75));
    }

    /**
     * 복사가 repository 직접 write 라 {@code RetrievalConfigService.set} 의 무효화를 안 탄다 — 복사 직전에
     * 누가 한 번만 읽어 두면 빈 map 이 캐시된 채 남아, row 는 옮겨졌는데 런타임은 default 로 도는
     * 같은 증상이 재현된다 (DB 를 봐도 값이 멀쩡해 더 찾기 어려운 형태로).
     */
    @Test
    void copyVersionData_invalidatesStaleEmptyCacheOfTargetVersion() {
        LayerVersion from = newVersion(3, "rc-cache-src");
        LayerVersion to = newVersion(4, "rc-cache-dst");

        saveOverride(from.getVersionId(), RetrievalDomain.EXPRESSION,
                RetrievalConfigKeys.WEIGHT_BM25, 3.25);
        em.flush();

        retrievalConfigService.resolveAll(to.getVersionId(), RetrievalDomain.EXPRESSION);

        dataCopyService.copyVersionData(from.getVersionId(), to.getVersionId());
        em.flush();
        em.clear();

        Map<String, Double> resolved =
                retrievalConfigService.resolveAll(to.getVersionId(), RetrievalDomain.EXPRESSION);
        assertThat(resolved).containsEntry(RetrievalConfigKeys.WEIGHT_BM25, 3.25);
    }

    @Test
    void copyVersionData_doesNotMaterializeGlobalDefaultsIntoVersion() {
        LayerVersion from = newVersion(5, "rc-global-src");
        LayerVersion to = newVersion(6, "rc-global-dst");

        // global default 를 version row 로 박아 넣으면 이후 default 갱신이 그 version 에 더는
        // 반영되지 않는다 — sparse override 모델이 깨진다.
        saveOverride(null, RetrievalDomain.EXPRESSION, RetrievalConfigKeys.WEIGHT_NGRAM_JACCARD, 1.0);
        em.flush();

        dataCopyService.copyVersionData(from.getVersionId(), to.getVersionId());
        em.flush();
        em.clear();

        assertThat(retrievalConfigRepository.findByVersionId(to.getVersionId())).isEmpty();
    }

    private LayerVersion newVersion(int version, String branchName) {
        return versionRepository.save(LayerVersion.builder()
                .universeId(universeIdFor(1))
                .version(version)
                .branchName(branchName).status(LayerVersionStatus.ACTIVE).build());
    }

    private void saveOverride(Long versionId, RetrievalDomain domain, String key, double value) {
        retrievalConfigRepository.save(RetrievalConfig.builder()
                .versionId(versionId).domain(domain.value())
                .configKey(key).configValue(value).build());
    }
}
