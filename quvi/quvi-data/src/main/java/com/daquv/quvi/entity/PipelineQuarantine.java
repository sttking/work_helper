package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
 * 변환이 싣지 않고 곁에 둔 레코드 하나. 레코드 원문은 at-rest 키로 봉한 채 text_store(PIPELINE_QUARANTINE, "{runId}",
 * "q{id}") 에 있다. 그 실행의 원본을 지울 때 함께 지운다.
 */
@Entity
@Table(name = "quvi_pipeline_quarantine")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PipelineQuarantine {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_pipeline_quarantine")
    @SequenceGenerator(name = "seq_quvi_pipeline_quarantine", sequenceName = "seq_quvi_pipeline_quarantine",
            allocationSize = 1)
    @Column(name = "pipeline_quarantine_id", nullable = false)
    private Long pipelineQuarantineId;

    @Column(name = "pipeline_run_id", nullable = false)
    private Long pipelineRunId;

    @Column(name = "pipeline_id", nullable = false)
    private Long pipelineId;

    @Column(name = "stream_table", length = 128, nullable = false)
    private String streamTable;

    @Column(name = "page_no", nullable = false)
    private int pageNo;

    // 쪽 안에서 1 부터.
    @Column(name = "record_no", nullable = false)
    private int recordNo;

    @Column(name = "column_name", length = 128)
    private String columnName;

    @Column(name = "reason", length = 1000, nullable = false)
    private String reason;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}
