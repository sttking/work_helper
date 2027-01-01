package com.daquv.quvi.service.universe.teardown;

import com.daquv.quvi.dto.universe.UniverseDeletionSummary;
import com.daquv.quvi.repository.ColumnProfileRepository;
import com.daquv.quvi.repository.ColumnProfileValueRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Column Profile 과 그 값 — 고객 column 의 값을 옮겨 담은 사본이다. 자동 수집은 해체 중이거나 사라진 Universe 를 보지 않으므로
 * 여기서 지우지 않으면 아무도 지우지 않는다.
 */
@Component
@RequiredArgsConstructor
public class ColumnProfileTeardown implements UniverseTeardownStep {

    private final ColumnProfileRepository profileRepository;
    private final ColumnProfileValueRepository valueRepository;

    @Override
    public void count(Long universeId, UniverseDeletionSummary.UniverseDeletionSummaryBuilder summary) {
        summary.columnProfiles(profileRepository.countByUniverseId(universeId))
                .columnProfileValues(valueRepository.countByProfileUniverseId(universeId));
    }

    @Override
    public List<Runnable> deletions(Long universeId) {
        return List.of(() -> {
            // 값은 profile 을 app 참조로만 가리킨다(FK 없음) — profile 보다 먼저 지워야 주인 잃은 행이 남지 않는다.
            valueRepository.deleteByProfileUniverseId(universeId);
            profileRepository.deleteByUniverseId(universeId);
        });
    }
}
