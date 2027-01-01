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
 * 한 EvalRunResult 안에서 tool 별 호출 횟수. {@code toolName} 은 <b>free text</b> —
 * 등록 도구 목록과 대조하지 않으므로 오타·폐기된 이름도 그대로 쌓인다.
 */
@Entity
@Table(name = "quvi_eval_run_result_tool_call")
@IdClass(EvalRunResultToolCall.PK.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EvalRunResultToolCall {

    @Id
    @Column(name = "result_id", nullable = false)
    private Long resultId;

    @Id
    @Column(name = "tool_name", nullable = false, length = 200)
    private String toolName;

    @Column(name = "call_count", nullable = false)
    private Integer callCount;

    @NoArgsConstructor
    @AllArgsConstructor
    public static class PK implements Serializable {
        private Long resultId;
        private String toolName;

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof PK)) return false;
            PK pk = (PK) o;
            return Objects.equals(resultId, pk.resultId) && Objects.equals(toolName, pk.toolName);
        }

        @Override
        public int hashCode() {
            return Objects.hash(resultId, toolName);
        }
    }
}
