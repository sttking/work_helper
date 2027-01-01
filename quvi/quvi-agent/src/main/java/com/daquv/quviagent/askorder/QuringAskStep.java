package com.daquv.quviagent.askorder;

import java.io.Serializable;

import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Ask 가 시작할 때의 단계 하나. */
@Entity
@Table(name = "quring_ask_step")
@IdClass(QuringAskStep.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringAskStep extends InsertedRow<QuringAskStep.Key> {

    @Id
    @Column(name = "ask_id", nullable = false)
    private Long askId;

    @Id
    @Column(name = "step_no", nullable = false)
    private Integer stepNo;

    @Column(name = "group_id")
    private Long groupId;

    @Column(name = "wait_min", nullable = false)
    private Integer waitMinutes;

    @Enumerated(EnumType.STRING)
    @Column(name = "counts_cd", length = 20, nullable = false)
    private WaitCounts counts;

    QuringAskStep(Long askId, int stepNo, AskOrder.Step step) {
        this.askId = askId;
        this.stepNo = stepNo;
        this.groupId = step.groupId();
        this.waitMinutes = step.waitMinutes();
        this.counts = step.counts();
    }

    @Override
    public Key getId() {
        return new Key(askId, stepNo);
    }

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    static class Key implements Serializable {
        private Long askId;
        private Integer stepNo;
    }
}
