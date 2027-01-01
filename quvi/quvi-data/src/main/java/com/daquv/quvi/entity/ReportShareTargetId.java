package com.daquv.quvi.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** {@link ReportShareTarget} 복합 PK (report_id, user_id). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ReportShareTargetId implements Serializable {
    private Long reportId;
    private String userId;
}
