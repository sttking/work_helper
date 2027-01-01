package com.daquv.quvi.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** {@link ReportViewerSlot} 복합 PK (report_id, user_id). */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ReportViewerSlotId implements Serializable {
    private Long reportId;
    private String userId;
}
