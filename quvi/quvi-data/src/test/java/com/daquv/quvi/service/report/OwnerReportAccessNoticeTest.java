package com.daquv.quvi.service.report;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.service.sql.access.AccessNotices;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 소유자의 보고서 행도 소유자 권한으로 셰이핑되므로, 그 실행이 남긴 고지가 소유자 화면에 뜬다. 고지를 모르는
 * 경로가 행을 다시 쓰면 앞 실행의 고지도 함께 사라진다 — 지금 행에 걸리지 않은 고지가 남지 않는다.
 *
 * Rule: AS-C2
 */
class OwnerReportAccessNoticeTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 920_801L;
    private static final List<String> NOTICE = AccessNotices.build(true, Set.of("aggregate"));

    @Autowired private ReportCrudService crudService;
    @Autowired private ReportService reportService;
    @Autowired private ReportDataStorageService dataStorageService;
    @Autowired private UserRepository quviUserRepository;
    @Autowired private UserRoleRepository userRoleRepository;
    @PersistenceContext private EntityManager em;

    @Test
    void ownersDetailCarriesTheNoticeOfTheRunThatProducedItsRows() {
        stand("notice-owner");
        Long reportId = given("notice-owner");
        dataStorageService.saveDatasets(reportId, rows("a"));
        dataStorageService.saveOwnerNotices(reportId, NOTICE);

        assertThat(reportService.getDetailRendered(reportId, "notice-owner").getNotices())
                .containsAll(NOTICE);
    }

    @Test
    void rewritingTheRowsDropsTheEarlierNotice() {
        stand("rewrite-owner");
        Long reportId = given("rewrite-owner");
        dataStorageService.saveDatasets(reportId, rows("a"));
        dataStorageService.saveOwnerNotices(reportId, NOTICE);

        dataStorageService.saveDatasets(reportId, rows("b"));

        assertThat(dataStorageService.readOwnerNotices(reportId)).isEmpty();
    }

    private static List<DatasetInfo> rows(String... firstColumn) {
        List<Object[]> body = new ArrayList<>();
        for (String v : firstColumn) {
            body.add(new Object[]{v});
        }
        DatasetInfo ds = new DatasetInfo();
        ds.setLabel("dataset");
        ds.setRows(new SqlResult(List.of(new ColumnHeader("dept", ColumnType.VARCHAR)), body), null);
        return List.of(ds);
    }

    private Long given(String userId) {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle("부서별 매출");
        request.setUserQuestion("이 범위의 매출을 보여줘");
        request.setSqlQuery("SELECT 1");
        request.setTemplateSource("<div>view-spec</div>");
        return crudService.save(request, userId).getReportId();
    }

    private void stand(String userId) {
        User user = quviUserRepository.saveAndFlush(User.builder().userId(userId).userPwd("pw").userNm(userId).build());
        UserFixtures.grant(userRoleRepository, userId, Set.<QuviRole>of());
        user.assignUniverse(UNIVERSE);
        quviUserRepository.saveAndFlush(user);
        em.flush();
    }
}
