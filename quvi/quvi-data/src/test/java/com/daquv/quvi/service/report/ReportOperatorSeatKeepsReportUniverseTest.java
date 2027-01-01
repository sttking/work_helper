package com.daquv.quvi.service.report;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.dto.savedsql.SavedSqlBindingSaveRequest;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.service.report.ReportCrudService.SaveOrigin;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: incident — 소유자가 다른 Universe 로 옮겨진 보고서를 운영자가 게이트로 열었는데, 그 뒤 소유자 자리로 다시 들어가며
 * 소유자의 지금 Universe 로 물어 갱신·저장·SQL 편집이 "없는 보고서" 로 끝났다. 게이트를 지난 소유자 자리는 보고서의 Universe 로 선다.
 */
class ReportOperatorSeatKeepsReportUniverseTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 920_711L;
    private static final Long ELSEWHERE = 920_712L;
    private static final String OWNER = "seat-owner";
    private static final String OPERATOR = "seat-boss";

    @Autowired private ReportCrudService crudService;
    @Autowired private SavedSqlBindingService savedSqlBindingService;
    @Autowired private SavedSqlRepository savedSqlRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserRoleRepository userRoleRepository;
    @PersistenceContext private EntityManager em;

    @Test
    void theOwnerSeatAfterTheGateStandsInTheReportsUniverse() {
        stand(OWNER, Set.of(), UNIVERSE);
        stand(OPERATOR, UserFixtures.OPERATOR_ROLES, UNIVERSE);
        Long reportId = crudService.save(request("고객 보고서"), OWNER).getReportId();
        // 게이트는 운영자가 선 Universe 로 지난다 — 그 뒤 소유자가 다른 Universe 로 배정됐다.
        stand(OWNER, Set.of(), ELSEWHERE);

        Report gated = crudService.requireWritable(reportId, ReportActor.operator(OPERATOR));
        ReportActor seat = ReportActor.ownerOf(gated);

        assertThatThrownBy(() -> crudService.getDetail(reportId, ReportActor.owner(OWNER)))
                .as("소유자의 지금 Universe 로 물으면 없는 것이다")
                .isInstanceOf(BusinessException.class);
        assertThat(crudService.getDetail(reportId, seat).getTitle()).isEqualTo("고객 보고서");
        assertThat(crudService.update(reportId, request("고친 제목"), seat, SaveOrigin.DELEGATED).getTitle())
                .isEqualTo("고친 제목");
    }

    @Test
    void aSavedSqlMadeForTheReportStandsInTheReportsUniverseNotTheOwnersCurrentOne() {
        stand(OWNER, Set.of(), UNIVERSE);
        stand(OPERATOR, UserFixtures.OPERATOR_ROLES, UNIVERSE);
        Long reportId = crudService.save(request("고객 보고서"), OWNER).getReportId();
        stand(OWNER, Set.of(), ELSEWHERE);
        ReportActor seat = ReportActor.ownerOf(crudService.requireWritable(reportId, ReportActor.operator(OPERATOR)));

        Long made = savedSqlBindingService.save(
                new SavedSqlBindingSaveRequest("SELECT 1", "SELECT 1", "[]", "이 범위의 매출을 보여줘",
                        null, null, false, null), OWNER, seat.universeId()).getBookmarkId();

        assertThat(savedSqlRepository.findById(made).orElseThrow().getUniverseId()).isEqualTo(UNIVERSE);
    }

    private static ReportSaveRequest request(String title) {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle(title);
        request.setUserQuestion("이 범위의 매출을 보여줘");
        request.setSqlQuery("SELECT 1");
        request.setTemplateSource("<div>x</div>");
        return request;
    }

    private void stand(String userId, Set<QuviRole> roles, Long universeId) {
        User user = userRepository.findLive(userId)
                .orElseGet(() -> {
                    User created = userRepository.saveAndFlush(User.builder()
                            .userId(userId).userPwd("pw").userNm(userId).build());
                    UserFixtures.grant(userRoleRepository, userId, roles);
                    return created;
                });
        user.assignUniverse(universeId);
        userRepository.saveAndFlush(user);
        em.flush();
    }
}
