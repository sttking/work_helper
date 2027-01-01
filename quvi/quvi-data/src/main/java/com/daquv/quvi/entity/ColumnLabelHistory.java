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
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * Column Label 한 행의 상태·문구가 한 번 바뀐 기록. 쌓기만 한다 — 라벨 행은 제자리에서 고쳐지므로
 * 누가 언제 무엇을 무엇으로 바꿨는지는 여기에만 남는다.
 *
 * <p>{@code *Before} 가 전부 null 이면 그 행이 이 변경으로 태어났다.
 */
@Entity
@Table(name = "quvi_column_label_history")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ColumnLabelHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_column_label_history")
    @SequenceGenerator(name = "seq_quvi_column_label_history", sequenceName = "seq_quvi_column_label_history",
            allocationSize = 1)
    @Column(name = "column_label_history_id", nullable = false)
    private Long columnLabelHistoryId;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "column_label_id", nullable = false)
    private Long columnLabelId;

    @Column(name = "column_name", nullable = false, length = 255)
    private String columnName;

    @Enumerated(EnumType.STRING)
    @Column(name = "action_cd", nullable = false, length = 20)
    private ColumnLabelHistoryAction action;

    @Column(name = "label_before", length = 500)
    private String labelBefore;

    @Column(name = "label_after", length = 500)
    private String labelAfter;

    @Column(name = "display_type_before", length = 20)
    private String displayTypeBefore;

    @Column(name = "display_type_after", length = 20)
    private String displayTypeAfter;

    @Enumerated(EnumType.STRING)
    @Column(name = "status_before", length = 20)
    private PromptStatus statusBefore;

    @Enumerated(EnumType.STRING)
    @Column(name = "status_after", length = 20)
    private PromptStatus statusAfter;

    @Column(name = "actor_id", nullable = false, length = 100)
    private String actorId;

    @Column(name = "changed_at", nullable = false)
    private LocalDateTime changedAt;

    @Builder
    public ColumnLabelHistory(Long universeId, Long columnLabelId, String columnName,
                              ColumnLabelHistoryAction action,
                              String labelBefore, String labelAfter,
                              String displayTypeBefore, String displayTypeAfter,
                              PromptStatus statusBefore, PromptStatus statusAfter, String actorId) {
        this.universeId = universeId;
        this.columnLabelId = columnLabelId;
        this.columnName = columnName;
        this.action = action;
        this.labelBefore = labelBefore;
        this.labelAfter = labelAfter;
        this.displayTypeBefore = displayTypeBefore;
        this.displayTypeAfter = displayTypeAfter;
        this.statusBefore = statusBefore;
        this.statusAfter = statusAfter;
        this.actorId = actorId;
        this.changedAt = LocalDateTime.now();
    }
}
