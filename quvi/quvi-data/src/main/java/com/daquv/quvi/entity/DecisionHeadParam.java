package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Training Run 이 학습한 Decision Head 가중치의 숫자 하나 — {@code part} 는 A(K×dim) · b(K) · mean(dim) · scale(dim). 한 run 의
 * 가중치는 그 run 의 행 전부이고, 만든 뒤 바뀌지 않는다.
 */
@Entity
@Table(name = "quvi_decision_head_param")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class DecisionHeadParam {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_decision_head_param")
    @SequenceGenerator(name = "seq_quvi_decision_head_param", sequenceName = "seq_quvi_decision_head_param",
            allocationSize = 50)
    private Long id;

    @Column(name = "training_run_id", nullable = false)
    private Long trainingRunId;

    @Column(name = "part", nullable = false, length = 10)
    private String part;

    @Column(name = "row_no", nullable = false)
    private int rowNo;

    @Column(name = "col_no", nullable = false)
    private int colNo;

    @Column(name = "param_value", nullable = false)
    private double paramValue;
}
