package com.daquv.quvi.entity;

import jakarta.persistence.*;

import lombok.*;

/** {@link DecodingRule} 의 설정 하나. 어떤 key 를 받고 값이 어느 범위인지는 규칙의 kind 가 정한다. */
@Entity
@Table(name = "quvi_decoding_rule_param",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_quvi_decoding_rule_param_rule_id_param_key",
                columnNames = {"rule_id", "param_key"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class DecodingRuleParam {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_decoding_rule_param")
    @SequenceGenerator(name = "seq_quvi_decoding_rule_param", sequenceName = "seq_quvi_decoding_rule_param",
            allocationSize = 1)
    private Long id;

    @Column(name = "rule_id", nullable = false)
    private Long ruleId;

    @Column(name = "param_key", nullable = false, length = 50)
    private String paramKey;

    @Column(name = "param_value", nullable = false, length = 500)
    private String paramValue;
}
