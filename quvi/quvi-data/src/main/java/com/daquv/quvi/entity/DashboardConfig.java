package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(name = "quvi_dashboard_config")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DashboardConfig {

    @Id
    @Column(name = "config_id")
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_dashboard_config")
    @SequenceGenerator(name = "seq_quvi_dashboard_config", sequenceName = "seq_quvi_dashboard_config", allocationSize = 1)
    private Long configId;

    @Column(name = "user_id", nullable = false)
    private String userId;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "report_id", nullable = false)
    private Long reportId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Builder
    public DashboardConfig(String userId, Long universeId, Long reportId) {
        this.userId = userId;
        this.universeId = universeId;
        this.reportId = reportId;
        this.createdAt = LocalDateTime.now();
    }
}
