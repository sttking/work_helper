package com.daquv.quvi.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** {@link UserSecondFactor} 복합 PK (user_id, factor_type). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class UserSecondFactorId implements Serializable {
    private String userId;
    private String factorType;
}
