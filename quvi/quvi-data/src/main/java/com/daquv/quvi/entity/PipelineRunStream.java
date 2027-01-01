package com.daquv.quvi.entity;

import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.entity.converter.BooleanIntegerConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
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
 * 실행 하나 안에서 Stream 하나가 한 일 — Stream 은 따로 싣고 따로 실패한다. 원본은 text_store(PIPELINE_RAW,
 * "{runId}:{streamTable}", "p{쪽}") 에 쪽마다 있다. 실행을 지우는 쪽이 함께 지운다(FK 없음).
 */
@Entity
@Table(name = "quvi_pipeline_run_stream")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PipelineRunStream {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_pipeline_run_stream")
    @SequenceGenerator(name = "seq_quvi_pipeline_run_stream", sequenceName = "seq_quvi_pipeline_run_stream",
            allocationSize = 1)
    @Column(name = "pipeline_run_stream_id", nullable = false)
    private Long pipelineRunStreamId;

    @Column(name = "pipeline_run_id", nullable = false)
    private Long pipelineRunId;

    @Column(name = "pipeline_id", nullable = false)
    private Long pipelineId;

    @Column(name = "stream_table", length = 128, nullable = false)
    private String streamTable;

    @Enumerated(EnumType.STRING)
    @Column(name = "state_cd", length = 20, nullable = false)
    private PipelineRunState state;

    @Column(name = "started_at", nullable = false)
    private LocalDateTime startedAt;

    @Column(name = "ended_at")
    private LocalDateTime endedAt;

    @Column(name = "raw_pages", nullable = false)
    private int rawPages;

    // 받기가 끝까지 간 원본만 replay 한다 — page 한도·조각 실패에서 멈춘 원본은 테이블의 일부다.
    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "raw_complete", nullable = false)
    @Builder.Default
    private Boolean rawComplete = Boolean.FALSE;

    @Column(name = "rows_fetched")
    private Long rowsFetched;

    @Column(name = "rows_loaded")
    private Long rowsLoaded;

    @Column(name = "rows_quarantined")
    private Long rowsQuarantined;

    // 행 조건이 거른 레코드 — 격리가 아니다. 받은 수(rows_fetched)에 든다.
    @Column(name = "rows_filtered")
    private Long rowsFiltered;

    // 넘침 정책이 반올림한·NULL 로 둔 값이 든 레코드 수 — 걸러짐·격리가 아니다. 실은 레코드에서만 센다(DP-I26).
    @Column(name = "rows_rounded")
    private Long rowsRounded;

    @Column(name = "rows_nulled")
    private Long rowsNulled;

    // 응답 규칙이 레코드 없이 끝낸 받기 수 — 실패가 아니라 허용된 빈 조각이다. null 은 HTTP 받기가 없었거나 이 칸이 생기기 전의 실행이다.
    @Column(name = "slices_empty")
    private Long slicesEmpty;

    // 이 실행이 cursor 를 옮긴 값 — 옮기지 않았으면 null.
    @Column(name = "cursor_value", length = PipelineCursor.VALUE_MAX_BYTES)
    private String cursorValue;

    @Column(name = "failure_reason", length = 2000)
    private String failureReason;

    @Column(name = "error_id", length = 64)
    private String errorId;

    public boolean isRawComplete() {
        return Boolean.TRUE.equals(rawComplete);
    }
}
