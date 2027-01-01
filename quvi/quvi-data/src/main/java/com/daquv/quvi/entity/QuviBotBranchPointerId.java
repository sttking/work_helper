package com.daquv.quvi.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** {@link QuviBotBranchPointer} 복합 PK (user_id, universe_id). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class QuviBotBranchPointerId implements Serializable {
    private String userId;
    private Long universeId;
}
