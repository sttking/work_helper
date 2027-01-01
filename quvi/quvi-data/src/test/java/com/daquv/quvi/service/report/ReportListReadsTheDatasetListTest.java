package com.daquv.quvi.service.report;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;

/**
 * Purpose: invariant — 보고서 목록의 질문과 "연결이 있나"는 dataset 목록에서 읽는다. 뒤에 더한 dataset 의 질문도 목록에서
 * 찾을 수 있다 — 보고서 행에 대표로 적힌 첫 dataset 의 것만 읽지 않는다.
 *
 * Rule: CR-I12
 */
class ReportListReadsTheDatasetListTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 920_701L;
    private static final String OWNER = "report-datasets-owner";

    @Autowired private ReportCrudService crudService;
    @Autowired private UserRepository userRepository;
    @Autowired private UserRoleRepository userRoleRepository;

    @Test
    void aQuestionAskedForALaterDatasetIsInTheList() {
        User user = userRepository.saveAndFlush(User.builder().userId(OWNER).userPwd("pw").userNm(OWNER).build());
        UserFixtures.grant(userRoleRepository, OWNER, Set.of());
        user.assignUniverse(UNIVERSE);
        userRepository.saveAndFlush(user);
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle("두 dataset 보고서");
        request.setUserQuestion("월별 매출");
        request.setTemplateSource("<div>view-spec</div>");
        request.setDatasetsJson("[{\"label\":\"A\",\"userQuestion\":\"월별 매출\",\"sqlQuery\":\"SELECT 1\"},"
                + "{\"label\":\"B\",\"userQuestion\":\"지점별 재고\",\"sqlQuery\":\"SELECT 2\"}]");
        Long reportId = crudService.save(request, OWNER).getReportId();

        assertThat(crudService.list(ReportActor.owner(OWNER))).filteredOn(r -> r.getReportId().equals(reportId)).singleElement()
                .satisfies(r -> assertThat(r.getUserQuestion()).contains("월별 매출").contains("지점별 재고"));
    }
}
