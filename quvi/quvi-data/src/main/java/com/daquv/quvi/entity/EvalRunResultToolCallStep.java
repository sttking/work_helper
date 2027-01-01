package com.daquv.quvi.entity;

import java.io.Serializable;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.IdClass;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 실행된 Trajectory 한 걸음 — 한 결과 안에서 {@code (turnIndex, seq)} 가 호출 하나를 유일하게 가리킨다.
 * 같은 도구를 두 번 부른 사건이 두 행으로 남는 것이 {@code quvi_eval_run_result_tool_call}(도구별
 * 횟수)와의 차이다.
 *
 * <p>호출 <b>인자</b>는 여기 없다 — text_store({@code EVAL_RUN_RESULT_TOOL_CALL_STEP}, entityId=
 * {@code "{resultId}:{turnIndex}:{seq}"}, field {@code "arguments"}) 에 산다. 이 행들만으로도
 * 순서·도구는 ANSI SQL 로 집계된다.
 *
 * <p>{@code toolName} 은 {@link EvalRunResultToolCall} 과 같이 free text 이며 <b>모델이 쓴 원문
 * 표기</b>다 — 대조하는 쪽이 canonical 로 접는다.
 */
@Entity
@Table(name = "quvi_eval_run_result_tool_call_step")
@IdClass(EvalRunResultToolCallStep.PK.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EvalRunResultToolCallStep {

    @Id
    @Column(name = "result_id", nullable = false)
    private Long resultId;

    @Id
    @Column(name = "turn_index", nullable = false)
    private Integer turnIndex;

    @Id
    @Column(name = "seq", nullable = false)
    private Integer seq;

    /** 이름을 못 읽은 호출(깨진 toolCall JSON)도 순번을 지키려고 행은 남긴다 → nullable. */
    @Column(name = "tool_name", length = 200)
    private String toolName;

    /** 시도됐으나 정책이 막아 실행되지 않은 호출. Prohibited Call의 판정 입력. */
    @Column(name = "refused")
    private Boolean refused;

    @NoArgsConstructor
    @AllArgsConstructor
    public static class PK implements Serializable {
        private Long resultId;
        private Integer turnIndex;
        private Integer seq;

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof PK)) return false;
            PK pk = (PK) o;
            return Objects.equals(resultId, pk.resultId)
                    && Objects.equals(turnIndex, pk.turnIndex)
                    && Objects.equals(seq, pk.seq);
        }

        @Override
        public int hashCode() {
            return Objects.hash(resultId, turnIndex, seq);
        }
    }
}
