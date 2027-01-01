package com.daquv.quvi.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** {@link ProspectorWatermark} 복합 PK (universe_id, user_id). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ProspectorWatermarkId implements Serializable {
    private Long universeId;
    private String userId;
}
