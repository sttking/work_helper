package com.daquv.quvi.service.universe.teardown;

import com.daquv.quvi.dto.universe.UniverseDeletionSummary;
import com.daquv.quvi.repository.SignalEventRepository;
import com.daquv.quvi.service.prospector.ProspectorSettingsService;
import com.daquv.quvi.service.suggestion.SuggestionStore;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/** Suggestion, Prospector 설정, 신호 사건({@code SignalEvent}). */
@Component
@RequiredArgsConstructor
public class SuggestionTeardown implements UniverseTeardownStep {

    private final SuggestionStore suggestionStore;
    private final ProspectorSettingsService prospectorSettingsService;
    private final SignalEventRepository signalEventRepository;

    @Override
    public void count(Long universeId, UniverseDeletionSummary.UniverseDeletionSummaryBuilder summary) {
        summary.suggestions(suggestionStore.listUniverse(universeId).size())
                .signals(signalEventRepository.countByUniverseId(universeId))
                .prospectorSettings(prospectorSettingsService.hasUniverseEntry(universeId) ? 1 : 0)
                .prospectorWatermarks(prospectorSettingsService.watermarkCount(universeId));
    }

    @Override
    public List<Runnable> deletions(Long universeId) {
        return List.of(
                () -> suggestionStore.deleteUniverse(universeId),
                () -> prospectorSettingsService.deleteUniverse(universeId),
                // SignalEvent 는 append-only 지만 Universe 가 사라지면 그 사건이 가리키는 turn 도 판정도 없다 —
                // 남겨 두면 어떤 큐에도 안 뜨는 채로 universe_id 만 든 고아 행이 된다.
                () -> signalEventRepository.deleteByUniverseId(universeId));
    }
}
