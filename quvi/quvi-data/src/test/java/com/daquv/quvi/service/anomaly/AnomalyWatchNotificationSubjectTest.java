package com.daquv.quvi.service.anomaly;

import com.daquv.quvi.entity.AnomalyRuleType;
import com.daquv.quvi.entity.AnomalySeverity;
import com.daquv.quvi.entity.Detection;
import com.daquv.quvi.entity.DetectionStatus;
import com.daquv.quvi.service.notification.NotificationContent;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/** Purpose: invariant — the Notification Anomaly Watch sends for a Detection names it "Detection", never a translation. */
class AnomalyWatchNotificationSubjectTest {

    @Test
    void notificationSubject_namesTheDetection() {
        Detection d = Detection.builder().detectionId(1L).universeId(7L).userId("user1")
                .ruleType(AnomalyRuleType.EXCESSIVE).severity(AnomalySeverity.HIGH).status(DetectionStatus.OPEN)
                .occurredAt(LocalDateTime.of(2026, 1, 1, 3, 0)).detectedAt(LocalDateTime.of(2026, 1, 1, 3, 5))
                .reason("r").dedupKey("k").build();

        NotificationContent content = AnomalyWatchService.contentOf(d, "https://quvi.example.com");

        assertThat(content.subject()).contains("Detection").doesNotContain("탐지");
    }
}
