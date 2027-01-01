package com.daquv.quviagent.askorder;

import java.io.Serializable;

import com.daquv.quviagent.support.InsertedRow;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 단계에 이름을 올린 사람 하나. */
@Entity
@Table(name = "quring_ask_order_person")
@IdClass(QuringAskOrderPerson.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringAskOrderPerson extends InsertedRow<QuringAskOrderPerson.Key> {

    @Id
    @Column(name = "order_id", nullable = false)
    private Long orderId;

    @Id
    @Column(name = "step_no", nullable = false)
    private Integer stepNo;

    @Id
    @Column(name = "person_no", nullable = false)
    private Integer personNo;

    @Column(name = "user_id", length = 100, nullable = false)
    private String userId;

    QuringAskOrderPerson(Long orderId, int stepNo, int personNo, String userId) {
        this.orderId = orderId;
        this.stepNo = stepNo;
        this.personNo = personNo;
        this.userId = userId;
    }

    @Override
    public Key getId() {
        return new Key(orderId, stepNo, personNo);
    }

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    static class Key implements Serializable {
        private Long orderId;
        private Integer stepNo;
        private Integer personNo;
    }
}
