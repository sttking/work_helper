package com.daquv.quvi.service.universe.teardown;

import com.daquv.quvi.dto.universe.UniverseDeletionSummary;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.sl.SlVersionDeletionService;
import com.daquv.quvi.service.sl.codemapping.CodeAutoValueStore;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Semantic Layer version 과 version 밖에 남는 Code Mapping. version 은 <b>기존 version 삭제 사슬을 그대로 쓴다</b> — 두 번째
 * 사슬을 만들면 새 자식 테이블이 붙을 때 한쪽만 갱신되고, 그 누락은 고아 행으로만 나타난다. 활성 main 을 지우는 진입점만
 * 해체용으로 따로 있다.
 */
@Component
@RequiredArgsConstructor
public class SemanticLayerTeardown implements UniverseTeardownStep {

    private final LayerVersionRepository versionRepository;
    private final SlVersionDeletionService versionDeletionService;
    private final CodeMappingRepository codeMappingRepository;
    private final CodeValueRepository codeValueRepository;
    private final CodeAutoValueStore codeAutoValueStore;

    @Override
    public void count(Long universeId, UniverseDeletionSummary.UniverseDeletionSummaryBuilder summary) {
        summary.versions(versionRepository.findByUniverseIdOrderByVersionDesc(universeId).size())
                .codeMappings(codeMappingRepository.countByUniverseId(universeId))
                .codeMappingCollectedValues(codeAutoValueStore.countInUniverse(universeId));
    }

    @Override
    public List<Runnable> deletions(Long universeId) {
        List<Runnable> units = new ArrayList<>();
        // version 하나가 커밋 하나다 — 100 개짜리 Universe 에서 마지막 하나가 실패해도 앞의 99 개는 커밋돼 있다.
        for (LayerVersion version : versionRepository.findByUniverseIdOrderByVersionDesc(universeId)) {
            Long versionId = version.getVersionId();
            units.add(() -> versionDeletionService.deleteVersionForTeardown(versionId));
        }
        // version 의 Code Mapping 은 위 version 사슬이 지웠다. 여기서는 version 밖에 남는 것 — 그 Universe 의 수집 값과,
        // 기동 이동이 아직 옮기지 못한 옛 행 — 을 지운다.
        units.add(() -> {
            codeMappingRepository.findByUniverseId(universeId).forEach(mapping -> {
                codeValueRepository.deleteByCodeMappingId(mapping.getId());
                codeMappingRepository.delete(mapping);
            });
            codeAutoValueStore.deleteUniverse(universeId);
        });
        return units;
    }
}
