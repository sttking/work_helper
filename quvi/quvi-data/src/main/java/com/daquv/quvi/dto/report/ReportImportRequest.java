package com.daquv.quvi.dto.report;

import lombok.Getter;
import lombok.Setter;

import java.util.Map;

@Getter
@Setter
public class ReportImportRequest {
    private Map<String, Object> bundle;
    private boolean setAsDashboard;
}
