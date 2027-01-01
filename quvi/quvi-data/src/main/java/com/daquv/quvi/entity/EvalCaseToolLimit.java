package com.daquv.quvi.entity;

import java.io.Serializable;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.ConstraintMode;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.IdClass;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import org.springframework.data.domain.Persistable;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Eval Case 의 tool 별 호출 한도.
 *
 * <p>키를 app 이 정하므로 Spring Data 의 기본 판정("id 가 있으면 기존 행")이면 save 가 행마다 merge → SELECT 를
 * 부른다. 그래서 새로 만든 인스턴스는 {@link #isNew()} 가 true 이고, DB 에서 읽히거나 저장된 뒤에는 false 다.
 */
@Entity
@Table(name = "quvi_eval_case_tool_limit")
@IdClass(EvalCaseToolLimit.PK.class)
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EvalCaseToolLimit implements Persistable<EvalCaseToolLimit.PK> {

    @Id
    @Column(name = "eval_case_id", nullable = false)
    private Integer evalCaseId;

    @Id
    @Column(name = "tool_name", nullable = false, length = 200)
    private String toolName;

    @Column(name = "max_count", nullable = false)
    private Integer maxCount;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "eval_case_id", insertable = false, updatable = false,
            foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    private EvalCase test;

    @Transient
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private boolean fresh = true;

    @Builder
    private EvalCaseToolLimit(Integer evalCaseId, String toolName, Integer maxCount) {
        this.evalCaseId = evalCaseId;
        this.toolName = toolName;
        this.maxCount = maxCount;
    }

    @Override
    @Transient
    public PK getId() {
        return new PK(evalCaseId, toolName);
    }

    @Override
    @Transient
    public boolean isNew() {
        return fresh;
    }

    @PostLoad
    @PostPersist
    void markPersisted() {
        this.fresh = false;
    }

    @NoArgsConstructor
    @AllArgsConstructor
    public static class PK implements Serializable {
        private Integer evalCaseId;
        private String toolName;

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof PK)) return false;
            PK pk = (PK) o;
            return Objects.equals(evalCaseId, pk.evalCaseId) && Objects.equals(toolName, pk.toolName);
        }

        @Override
        public int hashCode() {
            return Objects.hash(evalCaseId, toolName);
        }
    }
}
