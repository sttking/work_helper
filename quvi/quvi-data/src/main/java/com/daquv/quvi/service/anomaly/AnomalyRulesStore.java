package com.daquv.quvi.service.anomaly;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Universe 마다 탐지 규칙 한 칸. 읽기는 실패하지 않는다 — 읽지 못한 값은 {@link AnomalyRules#isUnreadable()} 표시를 단 기본값으로
 * 선다(꺼진 것과 가른다). 쓰기는 통째로 덮어쓴다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnomalyRulesStore {

    static final String FIELD = "rules";

    private final TextStoreService textStoreService;
    private final AnomalyFloorStore floorStore;

    public AnomalyRules load(Long universeId) {
        String json;
        try {
            json = textStoreService.read(TextStoreEntityType.ANOMALY_WATCH, String.valueOf(universeId), FIELD);
        } catch (RuntimeException e) {
            log.error("[anomaly-watch] 규칙 조회 실패 — 이번 점검은 건너뛴다 (universeId={}): {}", universeId, e.toString());
            return unreadable();
        }
        if (json == null || json.isBlank()) {
            return new AnomalyRules();
        }
        try {
            AnomalyRules rules = JsonMappers.DATE_AS_STRING.readValue(json, AnomalyRules.class);
            rules.normalize();
            return rules;
        } catch (Exception e) {
            log.error("[anomaly-watch] 규칙 파싱 실패 — 이번 점검은 건너뛴다 (universeId={}): {}", universeId, e.toString());
            return unreadable();
        }
    }

    /** 저장된 규칙이 있는가 — 꺼진 것과 읽지 못하는 것도 있는 것이다. */
    public boolean stored(Long universeId) {
        return textStoreService.exists(TextStoreEntityType.ANOMALY_WATCH, String.valueOf(universeId), FIELD);
    }

    private static AnomalyRules unreadable() {
        AnomalyRules rules = new AnomalyRules();
        rules.setUnreadable(true);
        return rules;
    }

    /** 저장된 규칙에 배포 하한을 걸어 읽는다 — 점검과 Detection 읽기는 이 값으로 돈다. */
    public AnomalyRules loadEffective(Long universeId) {
        return floorStore.load().apply(load(universeId));
    }

    public void save(Long universeId, AnomalyRules rules) {
        rules.normalize();
        // DEFAULT mapper 는 java.time 을 쓰지 못한다 — enabledAt 이 실린다.
        try {
            textStoreService.write(TextStoreEntityType.ANOMALY_WATCH, String.valueOf(universeId), FIELD,
                    JsonMappers.DATE_AS_STRING.writeValueAsString(rules));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("anomaly rules could not be serialized", e);
        }
    }
}
