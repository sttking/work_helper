package com.daquv.quvi.entity;

import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.PipelineRunTrigger;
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

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Pipeline 의 실행 한 번 — Stream 마다 한 일은 {@link PipelineRunStream} 에 있다.
 * WAITING 의 {@link #startedAt} 은 기다리기 시작한 때고, 자리를 얻어 RUNNING 이 될 때 다시 적힌다.
 */
@Entity
@Table(name = "quvi_pipeline_run")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PipelineRun {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_pipeline_run")
    @SequenceGenerator(name = "seq_quvi_pipeline_run", sequenceName = "seq_quvi_pipeline_run", allocationSize = 1)
    @Column(name = "pipeline_run_id", nullable = false)
    private Long pipelineRunId;

    @Column(name = "pipeline_id", nullable = false)
    private Long pipelineId;

    @Enumerated(EnumType.STRING)
    @Column(name = "trigger_cd", length = 20, nullable = false)
    private PipelineRunTrigger trigger;

    @Column(name = "replay_of_run_id")
    private Long replayOfRunId;

    @Enumerated(EnumType.STRING)
    @Column(name = "state_cd", length = 20, nullable = false)
    private PipelineRunState state;

    // KST 의 실행 날짜 — 날짜 변수와 snapshot 의 날짜가 이것이다. replay 는 원래 실행의 날짜를 이어받는다.
    @Column(name = "run_date", nullable = false)
    private LocalDate runDate;

    @Column(name = "started_by", length = 100)
    private String startedBy;

    @Column(name = "started_at", nullable = false)
    private LocalDateTime startedAt;

    @Column(name = "ended_at")
    private LocalDateTime endedAt;

    @Column(name = "rows_loaded")
    private Long rowsLoaded;

    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "raw_kept", nullable = false)
    @Builder.Default
    private Boolean rawKept = Boolean.FALSE;

    @Column(name = "failure_reason", length = 2000)
    private String failureReason;

    // 의존 실행이면 그것을 시작한 앞 Pipeline 의 실행.
    @Column(name = "upstream_run_id")
    private Long upstreamRunId;

    // replay·reset 이 고른 Stream 하나 — 비우면 모든 Stream.
    @Column(name = "target_stream", length = 128)
    private String targetStream;

    // 기간 변수 — backfill 은 사람이 준 기간, 그 밖은 실행 날짜 하루.
    @Column(name = "period_from")
    private LocalDate periodFrom;

    @Column(name = "period_to")
    private LocalDate periodTo;

    @Column(name = "rows_fetched")
    private Long rowsFetched;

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

    @Column(name = "error_id", length = 64)
    private String errorId;

    public boolean isRawKept() {
        return Boolean.TRUE.equals(rawKept);
    }
}
