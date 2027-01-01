package com.daquv.quvi.entity;

import java.io.Serializable;
import java.util.Objects;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class Nl2sqlResultRowId implements Serializable {

    private String workflowId;
    private Integer execIndex;
    private Integer rowNo;
    private Integer seq;

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Nl2sqlResultRowId that = (Nl2sqlResultRowId) o;
        return Objects.equals(workflowId, that.workflowId)
                && Objects.equals(execIndex, that.execIndex)
                && Objects.equals(rowNo, that.rowNo)
                && Objects.equals(seq, that.seq);
    }

    @Override
    public int hashCode() {
        return Objects.hash(workflowId, execIndex, rowNo, seq);
    }
}
