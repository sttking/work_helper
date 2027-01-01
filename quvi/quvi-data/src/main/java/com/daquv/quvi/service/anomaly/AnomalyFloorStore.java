package com.daquv.quvi.service.anomaly;

import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.Utf8Text;
import com.fasterxml.jackson.core.JsonProcessingException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 배포 전체의 하한 한 칸 — Universe 설정의 배포 행에 산다. 읽기는 실패하지 않는다: 깨진 JSON 은 기본 하한(가장 엄격한 쪽)으로
 * 선다. 하한이 풀리는 방향으로 실패하면 감사가 조용히 비기 때문이다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnomalyFloorStore {

    // 칸(VARCHAR(4000))은 byte 로 잰다. 하한은 정해진 항목과 저장한 사람 id 뿐이라 다 채워도 그 안이다 — 넘는다면 항목이 늘어난 것이다.
    public static final int MAX_JSON_BYTES = 4000;

    private final UniverseConfigRepository universeConfigRepository;

    public AnomalyFloor load() {
        String json;
        try {
            json = universeConfigRepository.findById(UniverseConfig.DEPLOYMENT_ROW_ID)
                    .map(UniverseConfig::getAnomalyFloor).orElse(null);
        } catch (RuntimeException e) {
            log.warn("[anomaly-watch] 하한 조회 실패 — 기본 하한: {}", e.toString());
            return normalized(new AnomalyFloor());
        }
        if (json == null || json.isBlank()) return normalized(new AnomalyFloor());
        try {
            return normalized(JsonMappers.DEFAULT.readValue(json, AnomalyFloor.class));
        } catch (Exception e) {
            log.warn("[anomaly-watch] 하한 파싱 실패 — 기본 하한: {}", e.toString());
            return normalized(new AnomalyFloor());
        }
    }

    @Transactional
    public void save(AnomalyFloor floor) {
        floor.normalize();
        String json;
        try {
            json = JsonMappers.DEFAULT.writeValueAsString(floor);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("anomaly floor could not be serialized", e);
        }
        if (Utf8Text.exceedsBytes(json, MAX_JSON_BYTES)) {
            throw new IllegalStateException("anomaly floor does not fit its column: " + json.length() + " chars");
        }
        universeConfigRepository.editRow(UniverseConfig.DEPLOYMENT_ROW_ID, row -> row.setAnomalyFloor(json));
    }

    private static AnomalyFloor normalized(AnomalyFloor floor) {
        floor.normalize();
        return floor;
    }
}
