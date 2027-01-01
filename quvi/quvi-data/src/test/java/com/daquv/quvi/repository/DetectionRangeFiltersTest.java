package com.daquv.quvi.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.AnomalyRuleType;
import com.daquv.quvi.entity.AnomalySeverity;
import com.daquv.quvi.entity.Detection;
import com.daquv.quvi.entity.DetectionStatus;

/**
 * Purpose: boundary — 대시보드의 사용자·규칙 유형 거름이 DB 조회 안에서 걸린다. 쪽을 먼저 자르고 거르면 오래된 일치가 빠진다.
 * 요약의 묶음 수도 같은 거름을 걸고 쪽 상한 없이 센다.
 */
class DetectionRangeFiltersTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 990_071L;
    private static final LocalDateTime FROM = LocalDateTime.of(2026, 10, 1, 0, 0);
    private static final LocalDateTime TO = LocalDateTime.of(2026, 11, 1, 0, 0);

    @Autowired private DetectionRepository alerts;

    private void save(String user, AnomalyRuleType type, int day, String key) {
        alerts.saveAndFlush(Detection.builder().universeId(UNIVERSE).userId(user).ruleType(type)
                .severity(AnomalySeverity.HIGH).status(DetectionStatus.OPEN)
                .occurredAt(FROM.plusDays(day)).detectedAt(FROM.plusDays(day)).reason("r").dedupKey(key).build());
    }

    @Test
    void theFiltersApplyBeforeThePageSoAnOldMatchIsNotLostBehindNewerRows() {
        // kim 의 EXCESSIVE 하나가 가장 오래됐고, 그 뒤로 다른 사용자·유형의 새로운 행이 쪽을 채운다.
        save("kim", AnomalyRuleType.EXCESSIVE, 1, "k-old");
        for (int i = 0; i < 5; i++) {
            save("lee", AnomalyRuleType.OFF_HOURS, 10 + i, "k-" + i);
        }
        PageRequest firstTwo = PageRequest.of(0, 2);

        assertThat(alerts.inRange(UNIVERSE, FROM, TO, firstTwo)).extracting(Detection::getUserId).doesNotContain("kim");

        List<Detection> byUser = alerts.inRangeByUser(UNIVERSE, FROM, TO, "kim", firstTwo);
        List<Detection> byType = alerts.inRangeByType(UNIVERSE, FROM, TO, AnomalyRuleType.EXCESSIVE, firstTwo);
        List<Detection> both = alerts.inRangeByUserAndType(UNIVERSE, FROM, TO, "kim", AnomalyRuleType.EXCESSIVE, firstTwo);
        assertThat(byUser).extracting(Detection::getDedupKey).containsExactly("k-old");
        assertThat(byType).extracting(Detection::getDedupKey).containsExactly("k-old");
        assertThat(both).extracting(Detection::getDedupKey).containsExactly("k-old");
    }

    @Test
    void theGroupedCountsApplyTheSameFiltersAndHaveNoPageCap() {
        for (int i = 0; i < 5; i++) {
            save("lee", AnomalyRuleType.OFF_HOURS, 10 + i, "c-" + i);
        }
        save("kim", AnomalyRuleType.EXCESSIVE, 1, "c-old");

        assertThat(total(alerts.countInRange(UNIVERSE, FROM, TO))).isEqualTo(6);
        assertThat(total(alerts.countInRangeByUser(UNIVERSE, FROM, TO, "lee"))).isEqualTo(5);
        assertThat(total(alerts.countInRangeByType(UNIVERSE, FROM, TO, AnomalyRuleType.EXCESSIVE))).isEqualTo(1);
        assertThat(total(alerts.countInRangeByUserAndType(UNIVERSE, FROM, TO, "lee", AnomalyRuleType.EXCESSIVE))).isZero();
    }

    private static long total(List<Object[]> grouped) {
        return grouped.stream().mapToLong(r -> ((Number) r[3]).longValue()).sum();
    }
}
