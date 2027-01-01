package com.daquv.quvi.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** {@link UserRecoveryCode} 복합 PK (user_id, code_hash). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class UserRecoveryCodeId implements Serializable {
    private String userId;
    private String codeHash;
}
