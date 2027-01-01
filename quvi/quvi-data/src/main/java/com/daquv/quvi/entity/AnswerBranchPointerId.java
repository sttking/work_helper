package com.daquv.quvi.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** {@link AnswerBranchPointer} 복합 PK (universe_id, user_id). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AnswerBranchPointerId implements Serializable {
    private Long universeId;
    private String userId;
}
