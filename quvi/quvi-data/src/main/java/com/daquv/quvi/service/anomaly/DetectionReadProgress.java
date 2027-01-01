package com.daquv.quvi.service.anomaly;

import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.UniverseConfigRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/** Universe 마다 Detection 읽기가 어디까지 훑었는지 한 칸. Prospector 가 읽은 자리와 섞이지 않는다. */
@Service
@RequiredArgsConstructor
public class DetectionReadProgress {

    private final UniverseConfigRepository universeConfigRepository;

    /** @return 훑은 자리. 아직 한 번도 훑지 않았으면 null */
    @Transactional(readOnly = true)
    public LocalDateTime cursor(Long universeId) {
        return universeConfigRepository.findById(universeId).map(UniverseConfig::getDetectionCursorAt).orElse(null);
    }

    @Transactional
    public void writeCursor(Long universeId, LocalDateTime at) {
        universeConfigRepository.editRow(universeId, row -> row.setDetectionCursorAt(at));
    }
}
