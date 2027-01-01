package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 보고서 하나의 자동 갱신 정책과 실행 상태 — 보고서마다 한 행이고, 행이 없으면 꺼진 것이다. 보고서를 지우는 쪽이 이 행도 함께
 * 지운다(FK 없음).
 *
 * <p>{@code probes} 는 감시 대상 목록의 JSON 텍스트다. 읽고 쓰는 것은 {@code RefreshPolicyStore} 뿐이다.
 */
@Entity
@Table(name = "quvi_report_auto_refresh")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReportAutoRefresh {

    public static final int PROBES_LENGTH = 4000;
    public static final int PROBE_VALUE_LENGTH = 4000;
    public static final int REASON_LENGTH = 1000;

    @Id
    @Column(name = "report_id", nullable = false)
    private Long reportId;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "interval_sec")
    private Integer intervalSec;

    @Column(name = "cron", length = 255)
    private String cron;

    @Column(name = "probes", length = PROBES_LENGTH)
    private String probes;

    @Column(name = "last_probe_value", length = PROBE_VALUE_LENGTH)
    private String lastProbeValue;

    @Column(name = "last_checked_at")
    private LocalDateTime lastCheckedAt;

    @Column(name = "last_refreshed_at")
    private LocalDateTime lastRefreshedAt;

    @Column(name = "consecutive_failures", nullable = false)
    private int consecutiveFailures;

    @Column(name = "last_error_reason", length = REASON_LENGTH)
    private String lastErrorReason;

    @Column(name = "suspended_reason", length = REASON_LENGTH)
    private String suspendedReason;
}
