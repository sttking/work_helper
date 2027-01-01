package com.daquv.quvi.service.report;

import com.daquv.quvi.service.report.ReportCrudService.SaveOrigin;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 기간 정책이 걷힌 뒤에는 저장하는 보고서의 dataset 이 옛 {@code periodMode} 키를 들고 있지 않다.
 *          그 전에 저장된 보고서에 남은 키는 읽을 때 무시되고 다음 저장에서 빠진다.
 */
class ReportSaveDropsRetiredPeriodModeKeyTest extends BaseIntegrationTest {

    private static final String USER = "period-key-user";
    private static final Long UNIVERSE = 920_702L;
    private static final String OLD_DATASETS = "[{\"label\":\"A\",\"sqlQuery\":\"SELECT 1\",\"periodMode\":\"ROLLING\"}]";

    @Autowired
    private ReportCrudService crudService;

    @Autowired
    private TextStoreService textStoreService;

    @Autowired
    private UserRepository userRepository;

    @BeforeEach
    void standUserInUniverse() {
        User user = userRepository.saveAndFlush(User.builder()
                .userId(USER).userPwd("pw").userNm(USER).build());
        user.assignUniverse(UNIVERSE);
        userRepository.saveAndFlush(user);
    }

    @Test
    @DisplayName("save: datasetsJson 에 실려 온 periodMode 키는 저장되지 않는다")
    void save_dropsPeriodMode() {
        Report saved = crudService.save(request(OLD_DATASETS), USER);

        assertThat(storedDatasets(saved.getReportId()))
                .contains("\"label\":\"A\"")
                .doesNotContain("periodMode");
    }

    @Test
    @DisplayName("update: periodMode 가 든 목록을 다시 저장하면 그 키가 빠진다")
    void update_dropsPeriodMode() {
        Report saved = crudService.save(request("[{\"label\":\"A\",\"sqlQuery\":\"SELECT 1\"}]"), USER);

        crudService.update(saved.getReportId(), request(OLD_DATASETS), ReportActor.owner(USER), SaveOrigin.OWNER);

        assertThat(storedDatasets(saved.getReportId()))
                .contains("\"label\":\"A\"")
                .doesNotContain("periodMode");
    }

    private ReportSaveRequest request(String datasetsJson) {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle("기간 키 보고서");
        request.setTemplateSource("<div>view-spec</div>");
        request.setDatasetsJson(datasetsJson);
        return request;
    }

    private String storedDatasets(Long reportId) {
        return textStoreService.read(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(reportId), "datasetsJson");
    }
}
