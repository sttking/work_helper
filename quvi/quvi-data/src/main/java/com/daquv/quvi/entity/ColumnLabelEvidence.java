package com.daquv.quvi.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * 한 alias 가 어떤 집계에서 나왔는지의 관측 기록 — 라벨 1회 생성 = 1행 (append-only).
 *
 * <p>라벨을 LLM 이 짓던 때의 기록이다. 새로 쓰거나 판정에 읽는 곳은 없고, 남은 행은 Universe 해체가 지운다.
 *
 * <p>종전에는 불변성 점수·감점 사유·컨텍스트 해시·성분 카운트를 함께 담았다. 자동 승격 게이트가
 * 폐기되면서 그 칸들이 죽었고 v2.13.2 가 지웠다.
 *
 * <p>FK 없음 — {@code candidateId} 는 app 이 관리하는 참조(참조무결성 app 소유). DB
 * {@code ON DELETE CASCADE} 에 기대지 않고, 후보를 지우는 경로가 증거를 먼저 명시 정리한다
 * (지금은 Universe 해체 하나 — 후보 프루닝이 생기면 같은 단계를 거친다).
 */
@Entity
@Table(name = "quvi_column_label_evidence")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ColumnLabelEvidence {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_col_label_evidence")
    @SequenceGenerator(name = "seq_quvi_col_label_evidence",
            sequenceName = "seq_quvi_col_label_evidence", allocationSize = 1)
    private Long id;

    /** {@link ColumnLabelCandidate#getId()} 참조 (app-managed, DB FK 아님). */
    @Column(name = "candidate_id", nullable = false)
    private Long candidateId;

    /** 집계 시그니처 {@code func:source_column[:식-지문]} — 다의성 판별·후속 그룹핑용 (nullable). */
    @Column(name = "signature", length = 255)
    private String signature;


    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @PrePersist
    public void prePersist() {
        if (this.createdAt == null) {
            this.createdAt = LocalDateTime.now();
        }
    }
}
