package com.daquv.quvi.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** {@link SuggestionTurn} 복합 PK (universe_id, workflow_id). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SuggestionTurnId implements Serializable {
    private Long universeId;
    private String workflowId;
}
