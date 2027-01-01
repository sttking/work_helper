package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import org.springframework.data.domain.Persistable;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * NL2SQL 결과 항목의 행 하나(의 조각). 행 JSON 이 4000 byte 를 넘으면 {@code seq} 로 나뉜다.
 *
 * <p>INSERT 전용이다 — 다시 쓸 때는 그 항목의 행을 지우고 넣는다. {@link #isNew()} 가 늘 true 라 save 가
 * merge(UPDATE) 로 가지 않는다({@link TextStore} 와 같은 이유).
 */
@Entity
@Table(name = "quvi_nl2sql_result_row")
@IdClass(Nl2sqlResultRowId.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Nl2sqlResultRow implements Persistable<Nl2sqlResultRowId> {

    @Id
    @Column(name = "workflow_id", length = 255, nullable = false)
    private String workflowId;

    @Id
    @Column(name = "exec_index", nullable = false)
    private Integer execIndex;

    @Id
    @Column(name = "row_no", nullable = false)
    private Integer rowNo;

    @Id
    @Column(name = "seq", nullable = false)
    private Integer seq;

    @Column(name = "content", length = 4000)
    private String content;

    @Override
    @Transient
    public Nl2sqlResultRowId getId() {
        return new Nl2sqlResultRowId(workflowId, execIndex, rowNo, seq);
    }

    @Override
    @Transient
    public boolean isNew() {
        return true;
    }
}
