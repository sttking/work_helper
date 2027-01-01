package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 비정상 조회 탐지 한 건. 바뀌는 것은 상태(확인·오탐 처리)뿐이다.
 *
 * <p>{@code reason} 은 수치만 든다 — 질문 본문·고객 값을 싣지 않는다. {@code dedupKey} 는 Universe 안에서 유일해
 * 같은 탐지를 다음 점검이 다시 만들지 않는다.
 */
@Entity
@Table(name = "quvi_anomaly_alert")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Detection {

    public static final int MAX_REASON_LENGTH = 500;

    @Id
    @Column(name = "anomaly_alert_id")
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_anomaly_alert")
    @SequenceGenerator(name = "seq_quvi_anomaly_alert", sequenceName = "seq_quvi_anomaly_alert", allocationSize = 1)
    private Long detectionId;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "user_id", length = 255, nullable = false)
    private String userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "rule_type", length = 30, nullable = false)
    private AnomalyRuleType ruleType;

    @Enumerated(EnumType.STRING)
    @Column(name = "severity", length = 10, nullable = false)
    private AnomalySeverity severity;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 20, nullable = false)
    private DetectionStatus status;

    @Column(name = "occurred_at", nullable = false)
    private LocalDateTime occurredAt;

    @Column(name = "detected_at", nullable = false)
    private LocalDateTime detectedAt;

    @Column(name = "reason", length = MAX_REASON_LENGTH, nullable = false)
    private String reason;

    @Column(name = "workflow_id", length = 255)
    private String workflowId;

    @Column(name = "session_id", length = 255)
    private String sessionId;

    @Column(name = "dedup_key", length = 300, nullable = false)
    private String dedupKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "detected_by", length = 10, nullable = false)
    @Builder.Default
    private AnomalyDetectedBy detectedBy = AnomalyDetectedBy.RULE;

    /** Detection 읽기가 고른 이유 코드. 규칙 점검의 탐지는 비운다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "reason_code", length = 30)
    private AnomalyReviewReason reasonCode;

    @Column(name = "reviewed_by", length = 255)
    private String reviewedBy;

    @Column(name = "reviewed_at")
    private LocalDateTime reviewedAt;
}
