package com.daquv.quvi.service.report;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — insert-validation(DB FK 가 강제하던 "참조 행 실재"를 app 이 검증) +
 *          Dashboard/Report = domain 격리 entity. FK 끄는 배포에서
 *          DB FK 가 막아주던 insert-time 참조 검증을 app 이 대행하므로, 존재하지 않는 report 로 dashboard 를
 *          설정하면 거부돼야 한다(dangling dashboard_config→report 방지, audit B1).
 */
class DashboardInsertValidationIntegrationTest extends BaseIntegrationTest {

    @Autowired private DashboardService dashboardService;

    @Test
    void setDashboard_rejectsNonexistentReport() {
        assertThatThrownBy(() ->
                dashboardService.setDashboard("u-dash-audit", 9_999_999L))
                .as("존재하지 않는 reportId 로 dashboard 설정은 거부돼야 한다 (insert-validation, FK 대체)")
                .isInstanceOf(BusinessException.class);
    }
}
