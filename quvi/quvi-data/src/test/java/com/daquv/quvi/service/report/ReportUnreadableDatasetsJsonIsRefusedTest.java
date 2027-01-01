package com.daquv.quvi.service.report;

import com.daquv.quvi.service.report.ReportCrudService.SaveOrigin;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.TextStoreService;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: incident — 읽을 수 없는 datasetsJson 으로 보고서를 갱신하면 저장은 그것을 null 로 써 보고서의 chip 이 모두 사라지고, 그
 * chip 이 든 Saved SQL 은 지울 때 datasetsJson 에서 모으므로 고아로 남았다. 읽을 수 없는 본문은 거절하고 저장된 chip 은 그대로 둔다.
 */
class ReportUnreadableDatasetsJsonIsRefusedTest extends BaseIntegrationTest {

    private static final String USER = "unreadable-datasets-user";
    private static final Long UNIVERSE = 920_703L;
    private static final String GOOD = "[{\"label\":\"A\",\"sqlQuery\":\"SELECT 1\"}]";

    @Autowired private ReportCrudService crudService;
    @Autowired private TextStoreService textStoreService;
    @Autowired private UserRepository userRepository;

    @BeforeEach
    void standUserInUniverse() {
        User user = userRepository.saveAndFlush(User.builder().userId(USER).userPwd("pw").userNm(USER).build());
        user.assignUniverse(UNIVERSE);
        userRepository.saveAndFlush(user);
    }

    @Test
    void anUpdateWithUnreadableDatasetsJsonIsRefusedAndTheStoredChipsStay() {
        Report saved = crudService.save(request(GOOD), USER);

        assertThatThrownBy(() -> crudService.update(saved.getReportId(), request("{not json"), ReportActor.owner(USER), SaveOrigin.OWNER))
                .isInstanceOf(BusinessException.class)
                .hasCauseInstanceOf(JsonProcessingException.class);

        assertThat(textStoreService.read(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(saved.getReportId()),
                "datasetsJson")).contains("\"label\":\"A\"");
    }

    private static ReportSaveRequest request(String datasetsJson) {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle("읽을 수 없는 본문 보고서");
        request.setTemplateSource("<div>view-spec</div>");
        request.setDatasetsJson(datasetsJson);
        return request;
    }
}
