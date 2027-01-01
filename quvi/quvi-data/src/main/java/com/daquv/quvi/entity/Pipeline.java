package com.daquv.quvi.entity;

import com.daquv.quvi.dto.pipeline.PipelineSourceKind;
import com.daquv.quvi.entity.converter.BooleanIntegerConverter;
import com.daquv.quvi.entity.converter.DbSecretConverter;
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
 * Pipeline 하나 — 대상 DB Source·일정과 실행 표시. 원천과 Stream 들은 text_store(PIPELINE, "{pipelineId}", "definition") 에 있다.
 * System Admin 이 저장한 정의가 곧 도는 정의다(DP-I1).
 * 일정 시점의 차지({@link #lastFireAt})와 실행 중 표시({@link #runningRunId})는 읽은 {@link #revision} 을 조건으로 건 UPDATE 한
 * 문장이라, 여러 instance 가운데 하나만 이긴다. 지우는 쪽이 실행·원본을 함께 지운다(FK 없음); 만든 것의 목록은 남는다.
 */
@Entity
@Table(name = "quvi_pipeline")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Pipeline {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_pipeline")
    @SequenceGenerator(name = "seq_quvi_pipeline", sequenceName = "seq_quvi_pipeline", allocationSize = 1)
    @Column(name = "pipeline_id", nullable = false)
    private Long pipelineId;

    @Column(name = "name", length = 200, nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_kind_cd", length = 20, nullable = false)
    private PipelineSourceKind sourceKind;

    @Column(name = "target_db_source_id", nullable = false)
    private Long targetDbSourceId;

    @Column(name = "target_schema", length = 128)
    private String targetSchema;

    @Column(name = "schedule_cron", length = 100)
    private String scheduleCron;

    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "enabled", nullable = false)
    @Builder.Default
    private Boolean enabled = Boolean.FALSE;

    // DB Source 비밀번호와 같은 길(SEC-I1). 읽는 자리는 sourceKey() 를 쓴다 — 열 수 없는 값은 던진다.
    @Convert(converter = DbSecretConverter.class)
    @Column(name = "source_key", length = 2000)
    private String sourceKey;

    @Column(name = "saved_by", length = 100, nullable = false)
    private String savedBy;

    @Column(name = "saved_at", nullable = false)
    private LocalDateTime savedAt;

    @Column(name = "enabled_at")
    private LocalDateTime enabledAt;

    // 마지막으로 차지한 일정 시점. 저장·켬 이전 시점과 함께 "이 시각 뒤의 시점만 돈다" 의 기준이다.
    @Column(name = "last_fire_at")
    private LocalDateTime lastFireAt;

    @Column(name = "running_run_id")
    private Long runningRunId;

    @Column(name = "running_owner_instance_id", length = 255)
    private String runningOwnerInstanceId;

    @Column(name = "running_owner_boot_id", length = 36)
    private String runningOwnerBootId;

    @Column(name = "running_since")
    private LocalDateTime runningSince;

    @Column(name = "skipped_count", nullable = false)
    private int skippedCount;

    @Column(name = "revision", nullable = false)
    private long revision;

    // 저장과 켬/끔마다 하나 오른다 — 사람이 본 정의가 지금 정의인지 이것으로 견준다. revision 은 실행 표시·건너뜀마다 올라 그 일을 못 한다.
    @Column(name = "definition_revision", nullable = false)
    private long definitionRevision;

    // 정의의 Operator — 아무도 누르지 않은 실행이 나가는 신원(DP-I22). 비어 있으면 savedBy 로 읽는다.
    @Column(name = "operator_user_id", length = 100)
    private String operatorUserId;

    // 일정 대신 이 Pipeline 의 SUCCEEDED 뒤에 돈다(DP-I17).
    @Column(name = "upstream_pipeline_id")
    private Long upstreamPipelineId;

    @Column(name = "notify_universe_id")
    private Long notifyUniverseId;

    @Column(name = "notify_recipient", length = 200)
    private String notifyRecipient;

    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "notify_on_failure")
    private Boolean notifyOnFailure;

    // 이만큼 FAILED 가 이어지면 한 번 알린다. 비우면 알리지 않는다.
    @Column(name = "notify_after_failures")
    private Integer notifyAfterFailures;

    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "notify_on_stale")
    private Boolean notifyOnStale;

    @Column(name = "freshness_minutes")
    private Integer freshnessMinutes;

    // 신선도 초과를 알린 시각 — 다음 SUCCEEDED 가 비운다. 비어 있을 때만 다시 알린다.
    @Column(name = "stale_notified_at")
    private LocalDateTime staleNotifiedAt;

    public boolean isEnabled() {
        return Boolean.TRUE.equals(enabled);
    }

    public String operator() {
        return operatorUserId != null && !operatorUserId.isBlank() ? operatorUserId : savedBy;
    }

    public String openSourceKey() {
        return DbSecretConverter.requireOpen(sourceKey);
    }

    public boolean hasSourceKey() {
        return sourceKey != null && !sourceKey.isEmpty();
    }
}
