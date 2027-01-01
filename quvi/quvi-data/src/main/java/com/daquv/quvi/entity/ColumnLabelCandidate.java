package com.daquv.quvi.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * 라벨 관측의 정체성 — (columnName, universeId, labelHash) 1조합 = 1행.
 *
 * <p>라벨을 LLM 이 짓던 때의 기록이다. 새로 쓰거나 판정에 읽는 곳은 없고, 남은 행은 {@link ColumnLabelEvidence} 와 함께
 * Universe 해체가 지운다.
 *
 * <p>FK 도 DB unique 도 없다 — 한 키에 여러 행이 남아 있을 수 있다.
 */
@Entity
@Table(name = "quvi_column_label_candidate")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ColumnLabelCandidate {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_col_label_candidate")
    @SequenceGenerator(name = "seq_quvi_col_label_candidate",
            sequenceName = "seq_quvi_col_label_candidate", allocationSize = 1)
    private Long id;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "column_name", nullable = false, length = 255)
    private String columnName;

    /** 정규화 라벨의 SHA-256 — 후보 식별 키 (consensus 그룹핑). */
    @Column(name = "label_hash", nullable = false, length = 64)
    private String labelHash;

    /** 라벨 원문 — 후보당 1회 저장(표시·감사용). */
    @Column(name = "label", nullable = false, length = 500)
    private String label;

    /** 최초 관측 시점. */
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    /** 최근 관측 시점(last-seen). */
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    public void prePersist() {
        LocalDateTime now = LocalDateTime.now();
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        this.updatedAt = now;
    }

    @PreUpdate
    public void preUpdate() {
        this.updatedAt = LocalDateTime.now();
    }
}
