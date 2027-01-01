package com.daquv.quvi.entity;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

// version_id NULL = domain global default. version_id 있으면 SL Version override (sparse — 변경된 키만 row).
@Entity
@Table(name = "quvi_retrieval_config",
        uniqueConstraints = @UniqueConstraint(name = "uq_retrieval_config",
                columnNames = {"version_id", "domain", "config_key"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RetrievalConfig {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_retrieval_config")
    @SequenceGenerator(name = "seq_quvi_retrieval_config",
            sequenceName = "seq_quvi_retrieval_config", allocationSize = 1)
    @Column(name = "config_id", nullable = false)
    private Long configId;

    @Column(name = "version_id")
    private Long versionId;

    @Column(name = "domain", nullable = false, length = 64)
    private String domain;

    @Column(name = "config_key", nullable = false, length = 128)
    private String configKey;

    @Column(name = "config_value", nullable = false)
    private double configValue;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Builder
    public RetrievalConfig(Long versionId, String domain, String configKey, double configValue) {
        this.versionId = versionId;
        this.domain = domain;
        this.configKey = configKey;
        this.configValue = configValue;
    }

    public void updateValue(double value) {
        this.configValue = value;
    }

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
        this.updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now();
    }
}
