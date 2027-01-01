package com.daquv.quvi.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** {@link RegisteredInstance} 복합 PK (instance_id, boot_id). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class RegisteredInstanceId implements Serializable {
    private String instanceId;
    private String bootId;
}
