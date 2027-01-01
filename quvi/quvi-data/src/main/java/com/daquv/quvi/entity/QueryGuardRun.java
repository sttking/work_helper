package com.daquv.quvi.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import java.time.LocalDateTime;

/**
 * 야간 Schedule 실행 이력.
 * 한 사이클을 run_id(uuid)로 묶고, 단계별로 N개 row 적재.
 * step_name = {@code QueryGuardScheduleService.STEP_NAMES} 의 한 단계, 또는 'cycle'(전체).
 * db_connection_id 는 운영자가 단일 단계를 DbSource 지정해 수동 실행했을 때만 채워진다 — 자동 사이클은
 * cycle row 와 step row 모두 null 이다.
 * error_message·metrics_json 은 컬럼이 아니라 quvi_text_store(entity_type="QUERY_GUARD_RUN")에 분할 저장한다 —
 * metrics 는 DbSource 마다 한 줄씩 늘어 길이 상한이 없다.
 */
@Entity
@Table(name = "quvi_query_guard_run")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class QueryGuardRun {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_yaja_pipeline_run")
    @SequenceGenerator(name = "seq_quvi_yaja_pipeline_run", sequenceName = "seq_quvi_yaja_pipeline_run", allocationSize = 1)
    private Long id;

    @Column(name = "run_id", nullable = false, length = 64)
    private String runId;

    @Column(name = "step_name", nullable = false, length = 50)
    private String stepName;

    @Column(name = "db_connection_id")
    private Long dbConnectionId;

    @Column(name = "started_at", nullable = false)
    private LocalDateTime startedAt;

    @Column(name = "ended_at")
    private LocalDateTime endedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private QueryGuardRunStatus status;

    /**
     * 이 RUNNING row 를 만든 인스턴스 식별자. 기동 시
     * {@code failOrphanedRunningRows} 가 "내 인스턴스(또는 legacy NULL)의 RUNNING 만" 마감해
     * 다중 인스턴스에서 타 인스턴스의 live run 을 stomp 하지 않게 한다. NULL = 이 컬럼 도입 전 row.
     */
    @Column(name = "owner_instance", length = 255)
    private String ownerInstance;

    /** {@code ownerInstance} 와 한 쌍인 그 process 의 boot id. NULL = 이 컬럼 도입 전 row. */
    @Column(name = "owner_boot_id", length = 36)
    private String ownerBootId;
}
