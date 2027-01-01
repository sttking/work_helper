package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 거둘 보고서 dataset 행 칸의 표시 — 행 칸({@code CUSTOM_REPORT_DATA_ROWS} 의 entity_id)마다 한 행. 정리가 그 칸을 다 비우면
 * 지운다. {@code markedAt} 은 UTC 다.
 */
@Entity
@Table(name = "quvi_report_rows_mark")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReportRowsMark {

    @Id
    @Column(name = "rows_ref", length = 255, nullable = false)
    private String rowsRef;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", length = 10, nullable = false)
    private ReportRowsMarkState state;

    @Column(name = "marked_at", nullable = false)
    private LocalDateTime markedAt;
}
