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

/** Ask Order 의 단계 하나 — {@code groupId} 가 없으면 사람은 {@link QuringAskOrderPerson} 에 있다. */
@Entity
@Table(name = "quring_ask_order_step")
@IdClass(QuringAskOrderStep.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringAskOrderStep extends InsertedRow<QuringAskOrderStep.Key> {

    @Id
    @Column(name = "order_id", nullable = false)
    private Long orderId;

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

    QuringAskOrderStep(Long orderId, int stepNo, AskOrder.Step step) {
        this.orderId = orderId;
        this.stepNo = stepNo;
        this.groupId = step.groupId();
        this.waitMinutes = step.waitMinutes();
        this.counts = step.counts();
    }

    @Override
    public Key getId() {
        return new Key(orderId, stepNo);
    }

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    static class Key implements Serializable {
        private Long orderId;
        private Integer stepNo;
    }
}
