package com.daquv.quvi.service.report;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.dto.report.ReportDetailResponse;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 보고서를 열 때 오는 갱신 시각은 스냅샷이 마지막으로 바뀐(저장·갱신) 시각이다. 제목 변경처럼 보고서 행만
 * 고치는 쓰기와 새 행을 하나도 얻지 못한 갱신은 그 시각을 옮기지 않고, 스냅샷을 다시 쓰면 옮긴다.
 *
 * Rule: CR-C38
 */
class ReportRefreshTimeIsSnapshotTimeTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 920_811L;
    private static final Instant LONG_AGO = Instant.parse("2026-01-02T03:04:05Z");

    @Autowired private ReportCrudService crudService;
    @Autowired private ReportService reportService;
    @Autowired private ReportDataStorageService dataStorageService;
    @Autowired private ReportRepository reportRepository;
    @Autowired private UserRepository quviUserRepository;
    @Autowired private UserRoleRepository userRoleRepository;
    @PersistenceContext private EntityManager em;

    @Test
    void renamingTheReportDoesNotMoveTheRefreshTime() {
        stand("refresh-time-owner");
        Long reportId = given("refresh-time-owner");
        dataStorageService.saveDatasets(reportId, rows());
        stampSnapshot(reportId, LONG_AGO);

        crudService.updateTitle(reportId, ReportActor.owner("refresh-time-owner"), "새 제목");
        em.flush();

        ReportDetailResponse detail = reportService.getDetailRendered(reportId, "refresh-time-owner");
        assertThat(detail.getRefreshedAt())
                .isEqualTo(LocalDateTime.ofInstant(LONG_AGO, ZoneId.systemDefault()));
    }

    @Test
    void rewritingTheSnapshotMovesTheRefreshTime() {
        stand("refresh-time-rewrite");
        Long reportId = given("refresh-time-rewrite");
        dataStorageService.saveDatasets(reportId, rows());
        stampSnapshot(reportId, LONG_AGO);

        dataStorageService.saveDatasets(reportId, rows());

        assertThat(reportService.getDetailRendered(reportId, "refresh-time-rewrite").getRefreshedAt())
                .isAfter(LocalDateTime.ofInstant(LONG_AGO, ZoneId.systemDefault()));
    }

    @Test
    void keepingTheEarlierRowsMovesNeitherTheRefreshTimeNorTheirNotices() {
        stand("refresh-time-kept");
        Long reportId = given("refresh-time-kept");
        dataStorageService.saveDatasets(reportId, rows());
        dataStorageService.saveOwnerNotices(reportId, List.of("일부 행만 보입니다"));
        stampSnapshot(reportId, LONG_AGO);

        dataStorageService.saveKeptDatasets(reportId, dataStorageService.getAllDatasets(reportId));

        assertThat(reportService.getDetailRendered(reportId, "refresh-time-kept").getRefreshedAt())
                .isEqualTo(LocalDateTime.ofInstant(LONG_AGO, ZoneId.systemDefault()));
        assertThat(dataStorageService.readOwnerNotices(reportId)).containsExactly("일부 행만 보입니다");
        assertThat(dataStorageService.getAllDatasets(reportId).get(0).totalRows()).isEqualTo(1);
    }

    @Test
    void aSnapshotWrittenBeforeTheTimeWasRecordedHasNoRefreshTime() {
        stand("refresh-time-legacy");
        Long reportId = given("refresh-time-legacy");
        dataStorageService.saveDatasets(reportId, rows());
        reportRepository.setSnapshotWrittenAt(reportId, null);

        assertThat(reportService.getDetailRendered(reportId, "refresh-time-legacy").getRefreshedAt()).isNull();
    }

    private void stampSnapshot(Long reportId, Instant at) {
        reportRepository.setSnapshotWrittenAt(reportId, LocalDateTime.ofInstant(at, ZoneOffset.UTC));
    }

    private static List<DatasetInfo> rows() {
        DatasetInfo ds = new DatasetInfo();
        ds.setLabel("dataset");
        ds.setRows(new SqlResult(List.of(new ColumnHeader("dept", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"a"})), null);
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
