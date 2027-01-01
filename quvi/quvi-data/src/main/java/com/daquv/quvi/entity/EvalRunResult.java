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
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import com.daquv.quvi.dto.eval.Verdict;

/**
 * 한 EvalRun 안에서 개별 테스트의 결과.
 * 세 축(Result/Time/Trajectory) pass 플래그 + 메트릭(시간/tool 호출 수)을 보관.
 * 긴 텍스트는 quvi_text_store (entity_type="EVAL_RUN_RESULT") 에 둔다 — 필드 이름의 정본은
 * {@code EvalRunService} 의 {@code FIELD_*} 상수다. 여기 나열하면 키가 늘 때마다 갈린다.
 */
@Entity
@Table(name = "quvi_eval_run_result")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EvalRunResult {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_test_run_result")
    @SequenceGenerator(name = "seq_quvi_test_run_result", sequenceName = "seq_quvi_test_run_result", allocationSize = 1)
    private Long id;

    @Column(name = "run_id", nullable = false)
    private Long runId;

    @Column(name = "eval_case_id")
    private Integer evalCaseId;

    // 이 테스트의 NL2SQL workflow 핸들 (quvi_workflow.workflow_id 논리 FK, 미강제).
    // 끝난 run 의 실패를 재실행 없이 getWorkflowTrace 로 드릴다운하기 위함.
    @Column(name = "workflow_id", length = 255)
    private String workflowId;

    // input_question 은 더 이상 컬럼이 아니다 — quvi_text_store
    // (entity_type=EVAL_RUN_RESULT, field_name="input_question") 에 분할 저장한다. 쓰기/읽기는
    // EvalRunService 의 다른 text_store 필드(gold_sql 등)와 동일 경로.

    @Column(name = "result_passed")
    private Boolean resultPassed;

    // Result 축의 판정(다섯). result_passed 는 이 값의 파생(== PASS)이라 하위 호환으로만 남는다 —
    // Undecidable·Grain·Range는 이 컬럼으로만 구분된다. 판정 넷 이전 run 의 행은 null.
    @Enumerated(EnumType.STRING)
    @Column(name = "result_verdict", length = 20)
    private Verdict resultVerdict;

    @Column(name = "verdict_detail", length = 4000)
    private String verdictDetail;

    @Column(name = "time_passed")
    private Boolean timePassed;

    @Column(name = "trajectory_passed")
    private Boolean trajectoryPassed;

    @Column(name = "overall_passed")
    private Boolean overallPassed;

    @Column(name = "nl2sql_time_ms")
    private Long nl2sqlTimeMs;

    @Column(name = "sql_exec_time_ms")
    private Long sqlExecTimeMs;

    @Column(name = "total_time_ms")
    private Long totalTimeMs;

    @Column(name = "total_tool_calls")
    private Integer totalToolCalls;

    /** 밖의 agent 가 밝힌 입력 token 수 — 서버는 재지 않는다. null = 밝히지 않았다. */
    @Column(name = "input_tokens")
    private Long inputTokens;

    @Column(name = "output_tokens")
    private Long outputTokens;

    @Column(name = "error_message", length = 2000)
    private String errorMessage;

    /** 이 결과가 쓴 Eval Profile 이름 — null 이면 실행한 사람의 Request Attribute 로 돌았다. */
    @Column(name = "eval_profile", length = 30)
    private String evalProfile;

    /** 대체 Gold 로 통과했을 때 그 1-based 번호. NULL = 주 Gold 로 판정했다. 이유 글은 text_store 에 있다. */
    @Column(name = "matched_gold_variant")
    private Integer matchedGoldVariant;

    // TRUE 면 Masking 재료가 있어야 열린다 — 재료(text_store)는 행보다 늦게 따로 커밋되어, 재료가 없는 것을 "가릴 것이 없다" 로
    // 읽지 않게 한다. 필요 없으면 NULL.
    @Column(name = "masking_material_required")
    private Boolean maskingMaterialRequired;

    public boolean requiresMaskingMaterial() {
        return Boolean.TRUE.equals(maskingMaterialRequired);
    }
}
