package com.daquv.quvi.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** {@link ReportValueSlot} 복합 PK (owner_key, user_id, dataset_idx). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ReportValueSlotId implements Serializable {
    private String ownerKey;
    private String userId;
    private Integer datasetIdx;
}
