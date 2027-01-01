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
 * Stream 하나의 cursor — 정의와 따로 산다. 그 Stream 의 적재가 바꿔 끼운 뒤에만 옮긴다. (pipeline_id, stream_table) 에 행
 * 하나뿐이다(UNIQUE). Pipeline 을 지우는 쪽이 함께 지운다.
 */
@Entity
@Table(name = "quvi_pipeline_cursor")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PipelineCursor {

    public static final int VALUE_MAX_BYTES = 4000;

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_pipeline_cursor")
    @SequenceGenerator(name = "seq_quvi_pipeline_cursor", sequenceName = "seq_quvi_pipeline_cursor", allocationSize = 1)
    @Column(name = "pipeline_cursor_id", nullable = false)
    private Long pipelineCursorId;

    @Column(name = "pipeline_id", nullable = false)
    private Long pipelineId;

    @Column(name = "stream_table", length = 128, nullable = false)
    private String streamTable;

    // 칸 type 의 글 모양(정수·소수는 그 숫자, 날짜는 ISO, 시각은 초까지 적은 ISO). TEXT cursor 칸은 4000 자까지라 그 폭을 둔다 —
    // Oracle 은 byte 를 세므로 실행이 바꿔 끼우기 전에 byte 로 잰다. null 이면 다음 실행이 처음부터 받아 다시 채운다.
    @Column(name = "cursor_value", length = VALUE_MAX_BYTES)
    private String cursorValue;

    @Column(name = "pipeline_run_id")
    private Long pipelineRunId;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
