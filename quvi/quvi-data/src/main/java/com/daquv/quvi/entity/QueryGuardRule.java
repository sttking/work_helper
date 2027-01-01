package com.daquv.quvi.entity;

import java.time.LocalDateTime;

import com.daquv.quvi.entity.converter.BooleanIntegerConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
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
 * DB Source 하나에 거는 Guard Rule 한 줄. {@code conditionText} 는 규칙 문법으로 읽힌 글 그대로(canonical text)라, 같은 조건은 같은 글이다.
 */
@Entity
@Table(name = "quvi_query_guard_rule")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class QueryGuardRule {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_query_guard_rule")
    @SequenceGenerator(name = "seq_quvi_query_guard_rule", sequenceName = "seq_quvi_query_guard_rule", allocationSize = 1)
    @Column(name = "query_guard_rule_id", nullable = false)
    private Long id;

    @Column(name = "db_connection_id", nullable = false)
    private Long dbConnectionId;

    @Column(name = "rule_name", nullable = false, length = 100)
    private String name;

    @Column(name = "condition_text", nullable = false, length = 500)
    private String conditionText;

    @Column(name = "guidance", length = 1000)
    private String guidance;

    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "enabled", nullable = false)
    private Boolean enabled;

    @Column(name = "updated_by", nullable = false, length = 100)
    private String updatedBy;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
