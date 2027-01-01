package com.daquv.quvi.controller;

import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.report.DashboardConfigRequest;
import com.daquv.quvi.entity.DashboardConfig;
import com.daquv.quvi.service.report.DashboardService;
import com.daquv.quvi.config.security.AuthContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/dashboard")
@RequiredArgsConstructor
public class DashboardController {

    private final DashboardService dashboardService;

    @PostMapping
    public ResponseEntity<SuccessResponse<Void>> setDashboard(
            @RequestBody DashboardConfigRequest request) {
        String userId = AuthContext.getCurrentUserId();
        dashboardService.setDashboard(userId, request.getReportId());
        return ResponseEntity.ok(SuccessResponse.success());
    }

    @GetMapping
    public ResponseEntity<SuccessResponse<Map<String, Object>>> getDashboard() {
        String userId = AuthContext.getCurrentUserId();
        Long reportId = dashboardService.getDashboard(userId)
                .map(DashboardConfig::getReportId)
                .orElse(null);

        return ResponseEntity.ok(SuccessResponse.success(Map.of("reportId", reportId != null ? reportId : "")));
    }

    @PostMapping("/delete")
    public ResponseEntity<SuccessResponse<Void>> removeDashboard() {
        String userId = AuthContext.getCurrentUserId();
        dashboardService.removeDashboard(userId);
        return ResponseEntity.ok(SuccessResponse.success());
    }
}
