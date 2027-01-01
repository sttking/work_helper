package com.daquv.quvi.entity;

import com.daquv.quvi.dto.pipeline.PipelineObjectKind;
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
 * QUVI 가 대상 DB Source 에 만든 스키마·테이블 하나. 만들기 전에 넣고 지운 뒤에 뺀다 — 목록에 없는 것은 QUVI 가 만든 것이 아니다.
 * Pipeline 을 지워도 남는다({@link #pipelineId} 는 그때 null, 이름은 남긴다). 세대도 이 목록의 테이블이다.
 */
@Entity
@Table(name = "quvi_pipeline_object")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PipelineObject {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_pipeline_object")
    @SequenceGenerator(name = "seq_quvi_pipeline_object", sequenceName = "seq_quvi_pipeline_object", allocationSize = 1)
    @Column(name = "pipeline_object_id", nullable = false)
    private Long pipelineObjectId;

    @Column(name = "pipeline_id")
    private Long pipelineId;

    @Column(name = "pipeline_name", length = 200, nullable = false)
    private String pipelineName;

    @Column(name = "db_source_id", nullable = false)
    private Long dbSourceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind_cd", length = 20, nullable = false)
    private PipelineObjectKind kind;

    @Column(name = "schema_name", length = 128)
    private String schemaName;

    // 스키마면 null.
    @Column(name = "object_name", length = 128)
    private String objectName;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    // 이것이 속한 Stream 의 테이블 이름 — Stream 의 테이블·자식 테이블·세대. 스키마는 null.
    @Column(name = "stream_table", length = 128)
    private String streamTable;

    // 바꿔 끼우기가 비켜 둔 세대면 그 시각 — 가장 늦은 것이 되돌리기가 돌려놓는 세대다. 세대가 아니면 null.
    @Column(name = "set_aside_at")
    private LocalDateTime setAsideAt;

    // 대상을 마지막으로 읽은 때 보였는가 — 아직 읽지 않았으면 null. 읽기가 실패하면 바꾸지 않는다(DP-I4).
    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "present")
    private Boolean present;

    @Column(name = "row_count")
    private Long rowCount;

    @Column(name = "checked_at")
    private LocalDateTime checkedAt;

    @Column(name = "last_load_at")
    private LocalDateTime lastLoadAt;
}
