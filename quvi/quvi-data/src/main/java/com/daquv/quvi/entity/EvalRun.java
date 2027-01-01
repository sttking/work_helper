package com.daquv.quvi.entity;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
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

/**
 * eval batch 실행(run)의 메타데이터.
 * 한 batch에서 N개 테스트가 실행되며, 각 결과는 EvalRunResult에 저장된다.
 * 긴 텍스트(예: eval-settings JSON snapshot)는 quvi_text_store
 * (entity_type="EVAL_RUN")에 별도 저장.
 */
@Entity
@Table(name = "quvi_eval_run")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EvalRun {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_test_run")
    @SequenceGenerator(name = "seq_quvi_test_run", sequenceName = "seq_quvi_test_run", allocationSize = 1)
    private Long id;

    @Column(name = "started_at", nullable = false)
    private LocalDateTime startedAt;

    @Column(name = "finished_at")
    private LocalDateTime finishedAt;

    @Column(name = "triggered_by", length = 200)
    private String triggeredBy;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    // 이 batch 가 실행된 semantic layer version (LayerVersion.version_id 논리 참조, FK 미강제).
    // version 별 "케이스별 최신 결과" 조회와 version merge(carry)/delete(cascade) 정리의 키. null = version 미지정(main 매핑).
    @Column(name = "version_id")
    private Long versionId;

    @Column(name = "label", length = 500)
    private String label;

    @Column(name = "total_count", nullable = false)
    private Integer totalCount;

    @Column(name = "pass_count", nullable = false)
    private Integer passCount;

    @Column(name = "fail_count", nullable = false)
    private Integer failCount;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private EvalRunStatus status;

    /** 이 run 을 돌리는 인스턴스({@code InstanceIdProvider}). NULL = 이 column 도입 전 행. */
    @Column(name = "owner_instance", length = 255)
    private String ownerInstance;

    /** {@code ownerInstance} 와 한 쌍인 그 process 의 boot id. NULL = 이 column 도입 전 행. */
    @Column(name = "owner_boot_id", length = 36)
    private String ownerBootId;

    /** 이 run 이 돈 Effort Preset — 단계 없이 돌았거나 이 column 도입 전 행이면 NULL. 같은 단계의 직전 run 을 거르는 키. */
    @Column(name = "effort_preset", length = 16)
    private String effortPreset;

    /** 이 run 이 돌던 때의 설정이 있는 version — 시작할 때 한 번 쓴다. NULL = 기록 없음(기능 이전·실패·꺼짐). */
    @Column(name = "settings_version_id")
    private Long settingsVersionId;

    // run 이 시작할 때 적은 시작 위치 — 분기점은 rebase 로 바뀌고 Branch 는 지워지거나 merge 되어 나중에 읽으면 틀린다.
    // 이 run 이 무엇을 가리키는지가 아니라 그때의 사실이라 갱신하지 않는다. startedOnKind 가 NULL 이면 적어 두지 않은 run 이다.
    @Column(name = "started_on_kind", length = 20)
    private String startedOnKind;

    @Column(name = "started_on_branch_name", length = 200)
    private String startedOnBranchName;

    @Column(name = "started_on_branch_version")
    private Integer startedOnBranchVersion;

    @Column(name = "started_on_branch_version_id")
    private Long startedOnBranchVersionId;

    @Column(name = "started_on_base_version_id")
    private Long startedOnBaseVersionId;

    @Column(name = "started_on_base_version_number")
    private Integer startedOnBaseVersionNumber;

    @Column(name = "started_on_base_branch_name", length = 200)
    private String startedOnBaseBranchName;

    /**
     * 밖의 agent 가 도는 run 이 마지막으로 답을 받은 때 — 열 때 한 번 쓰고 답을 맡을 때마다 고친다. 이 run 은 어느 process 도
     * 돌리지 않아 Workflow 가 없으므로, 고아 판정이 마지막 활동으로 이것을 읽는다. NULL = 서버가 도는 run.
     */
    @Column(name = "last_answer_at")
    private LocalDateTime lastAnswerAt;
}
