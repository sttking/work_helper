package com.daquv.quvi.dto.report;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReportSummaryResponse {
    private Long reportId;
    private String title;
    private String userQuestion;
    private LocalDateTime createdAt;
    private boolean hasBookmark;
    @JsonUnwrapped
    private ReportAccessView access;
}
