package com.daquv.quvi.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.util.Comparator;

@Entity
@Table(name = "quvi_column_label")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class ColumnLabel {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_column_label")
    @SequenceGenerator(name = "seq_quvi_column_label", sequenceName = "seq_quvi_column_label", allocationSize = 1)
    private Long id;

    @Column(name = "column_name", nullable = false, length = 255)
    private String columnName;

    @Column(name = "label", nullable = false, length = 500)
    private String label;

    @Column(name = "display_type", nullable = false, length = 20)
    private String displayType;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "status", nullable = false, length = 20)
    @Enumerated(EnumType.STRING)
    @Builder.Default
    private PromptStatus status = PromptStatus.ACTIVE;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "reviewed_by", length = 100)
    private String reviewedBy;

    @Column(name = "reviewed_at")
    private LocalDateTime reviewedAt;

    @PrePersist
    public void prePersist() {
        this.createdAt = LocalDateTime.now();
        this.updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    public void preUpdate() {
        this.updatedAt = LocalDateTime.now();
    }

    /**
     * 사람이 정하지 않고 자동으로 ACTIVE 가 됐던 행의 {@code reviewedBy} 마커 — 사람 승인과 구분한다. 그때의
     * history 의 Actor 도 이 이름이다. 새로 쓰는 곳은 없지만 저장된 값이고 화면이 이 문자열로 시스템 Actor 를 가린다.
     */
    public static final String AUTO_GATE_REVIEWER = "auto-gate";

    /**
     * 같은 (컬럼, Universe)에 라벨이 여럿일 수 있다 — domain 축이 Universe 로 합쳐지면서 옛 스코프의
     * 행들이 나란히 남는다. 지우지 않고 고르며, 고르는 규칙은 여기 하나다: 사람 승인 → 최근 갱신 →
     * 큰 id. 가장 큰 것이 이긴다.
     */
    public static final Comparator<ColumnLabel> PRECEDENCE = Comparator
            .comparing((ColumnLabel cl) -> cl.reviewedBy != null
                    && !AUTO_GATE_REVIEWER.equals(cl.reviewedBy))
            .thenComparing(cl -> cl.updatedAt, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(cl -> cl.id, Comparator.nullsFirst(Comparator.naturalOrder()));

    public boolean isActive() {
        return PromptStatus.ACTIVE == this.status;
    }

    public boolean isPending() {
        return PromptStatus.PENDING == this.status;
    }

    public boolean isRejected() {
        return PromptStatus.REJECTED == this.status;
    }

    public void update(String label, String displayType, PromptStatus status) {
        if (label != null) this.label = label;
        if (displayType != null) this.displayType = displayType;
        if (status != null) this.status = status;
    }

    /** 계약: 둘 다 덮는다 — null 을 건너뛰는 {@link #update} 와 달리 그대로 쓴다. */
    public void relabel(String label, String displayType) {
        this.label = label;
        this.displayType = displayType;
    }

    public void deactivate() {
        this.status = PromptStatus.DEACTIVE;
    }

    public void approve(String reviewedBy) {
        this.status = PromptStatus.ACTIVE;
        this.reviewedBy = reviewedBy;
        this.reviewedAt = LocalDateTime.now();
    }

    public void reject(String reviewedBy) {
        this.status = PromptStatus.REJECTED;
        this.reviewedBy = reviewedBy;
        this.reviewedAt = LocalDateTime.now();
    }
}
