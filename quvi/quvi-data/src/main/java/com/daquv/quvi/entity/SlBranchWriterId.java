package com.daquv.quvi.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** {@link SlBranchWriter} 복합 PK (version_id, user_id). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SlBranchWriterId implements Serializable {
    private Long versionId;
    private String userId;
}
