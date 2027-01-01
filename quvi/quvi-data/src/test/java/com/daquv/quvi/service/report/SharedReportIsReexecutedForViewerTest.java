package com.daquv.quvi.service.report;

import com.daquv.quvi.fixture.UserFixtures;
import java.util.Set;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 공유는 문장을 나르지 행을 나르지 않는다. 범위에 공유된 보고서를 남이 열면
 * 저장된 행이 아니라 <b>그 사람 신원으로 다시 돈 결과</b>를 보이고, 그 행은 사람마다 따로 산다.
 *
 * <p>세 가지를 함께 잠근다. 하나라도 빠지면 셰이핑이 막았을 행이 공유 목록을 통해 샌다:
 * 사람 칸이 소유자의 canonical 스냅샷을 덮지 않는다 · 실행이 실패해도 소유자 행으로 떨어지지
 * 않는다 · Access Rule 이 없는 범위에서는 재실행하지 않는다(값은 없고 비용만 있다).
 *
 * Rule: CR-I20
 */
class SharedReportIsReexecutedForViewerTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 920_701L;

    @Autowired private ReportCrudService crudService;
    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private ReportService reportService;
    @Autowired private ReportDataStorageService dataStorageService;
    @Autowired private ReportRepository reportRepository;
    @Autowired private UserRepository quviUserRepository;
    @PersistenceContext private EntityManager em;

    @Test
    void viewerRowsNeverOverwriteTheOwnersSnapshot() {
        stand("viewer-owner", UserFixtures.OPERATOR_ROLES, UNIVERSE);
        stand("viewer-peer", Set.of(), UNIVERSE);
        stand("viewer-peer2", Set.of(), UNIVERSE);
        Long reportId = given("부서별 매출", "viewer-owner");

        dataStorageService.saveDatasets(reportId, rows("owner-a", "owner-b", "owner-c"));
        dataStorageService.saveDatasetsForViewer(reportId, "viewer-peer", "stamp-1", List.of(), rows("peer-a"));
        dataStorageService.saveDatasetsForViewer(reportId, "viewer-peer2", "stamp-1", List.of(), rows());

        assertThat(firstColumnValues(dataStorageService.getAllDatasets(reportId)))
                .as("소유자 칸은 남이 열어도 그대로다")
                .containsExactly("owner-a", "owner-b", "owner-c");
        assertThat(firstColumnValues(dataStorageService.getAllDatasetsForViewer(reportId, "viewer-peer")))
                .as("여는 사람은 자기 권한으로 조회된 행만 본다")
                .containsExactly("peer-a");
        assertThat(firstColumnValues(dataStorageService.getAllDatasetsForViewer(reportId, "viewer-peer2")))
                .as("권한 범위 안에 행이 없으면 0행이다 — 앞사람 행으로 채우지 않는다")
                .isEmpty();
    }

    @Test
    void staleViewerRowsAreDiscardedWhenTheStatementChanges() {
        stand("stamp-owner", UserFixtures.OPERATOR_ROLES, UNIVERSE);
        stand("stamp-peer", Set.of(), UNIVERSE);
        Long reportId = given("지점별 매출", "stamp-owner");
        dataStorageService.saveDatasetsForViewer(reportId, "stamp-peer", "stamp-1", List.of(), rows("old"));

        assertThat(dataStorageService.hasFreshViewerSnapshot(reportId, "stamp-peer", "stamp-1"))
                .as("같은 문장이면 다시 돌지 않는다")
                .isTrue();
        assertThat(dataStorageService.hasFreshViewerSnapshot(reportId, "stamp-peer", "stamp-2"))
                .as("소유자가 SQL 을 고치면 이 칸은 없는 것이 된다")
                .isFalse();
    }

    @Test
    void viewerRowsAreClearedWhenSharingIsTakenDown() {
        stand("down-owner", UserFixtures.OPERATOR_ROLES, UNIVERSE);
        stand("down-peer", Set.of(), UNIVERSE);
        Long reportId = given("주간 리포트", "down-owner");
        crudService.share(reportId, "down-owner");
        dataStorageService.saveDatasetsForViewer(reportId, "down-peer", "stamp-1", List.of(), rows("peer-a"));
        em.flush();
        em.clear();

        crudService.unshare(reportId, "down-owner");
        em.flush();

        assertThat(dataStorageService.getAllDatasetsForViewer(reportId, "down-peer"))
                .as("내린 뒤 다시 열었을 때 그때 조회된 옛 행이 되살아나면 안 된다")
                .isEmpty();
    }

    @Test
    void viewerRowsAreClearedWhenTheReportIsDeleted() {
        stand("gc-owner", UserFixtures.OPERATOR_ROLES, UNIVERSE);
        stand("gc-peer", Set.of(), UNIVERSE);
        Long reportId = given("삭제될 보고서", "gc-owner");
        dataStorageService.saveDatasetsForViewer(reportId, "gc-peer", "stamp-1", List.of(), rows("peer-a"));
        em.flush();
        em.clear();

        crudService.delete(reportId, ReportActor.owner("gc-owner"));
        em.flush();

        assertThat(dataStorageService.getAllDatasetsForViewer(reportId, "gc-peer"))
                .as("보고서가 사라지면 사람 칸도 함께 사라진다")
                .isEmpty();
    }

    @Test
    void failedReexecutionDoesNotFallBackToTheOwnersRows() {
        stand("fail-owner", UserFixtures.OPERATOR_ROLES, UNIVERSE);
        stand("fail-peer", Set.of(), UNIVERSE);
        Long reportId = given("실행할 수 없는 보고서", "fail-owner");
        dataStorageService.saveDatasets(reportId, rows("owner-only"));
        em.flush();
        em.clear();

        // 이 범위에는 실행 좌표(접속)가 없어 재조회가 한 건도 못 돈다.
        Report report = reportRepository.findById(reportId).orElseThrow();
        assertThatThrownBy(() -> reportService.ensureViewerSnapshot(report, "fail-peer", false))
                .as("빈 보고서와 고장 난 보고서를 가른다")
                .isInstanceOf(BusinessException.class);

        assertThat(dataStorageService.getAllDatasetsForViewer(reportId, "fail-peer"))
                .as("실패한 재조회가 소유자 행을 이 사람 칸에 심으면 안 된다")
                .isEmpty();
        assertThat(firstColumnValues(dataStorageService.getAllDatasets(reportId)))
                .as("소유자 칸은 남의 실패로 흔들리지 않는다")
                .containsExactly("owner-only");
    }

    @Test
    void operatorPassesTheSnapshotGateOnAnotherUsersTargetedReport() {
        stand("gate-owner", UserFixtures.OPERATOR_ROLES, UNIVERSE);
        stand("gate-operator", UserFixtures.OPERATOR_ROLES, UNIVERSE);
        stand("gate-target", Set.of(), UNIVERSE);
        Long reportId = given("지정 공유 보고서", "gate-owner");
        crudService.shareToUsers(reportId, List.of("gate-target"), ReportActor.owner("gate-owner"));
        em.flush();
        em.clear();
        Report report = reportRepository.findById(reportId).orElseThrow();

        // 운영자는 받는 사람 목록에 없어도 화면 게이트를 지난다 — 안쪽 채움이 같은 폭으로 읽어야
        // 열람이 "없는 보고서"로 끊기지 않는다. 이 범위에는 실행 좌표가 없어 재조회 자체는 실패한다.
        assertThatThrownBy(() -> reportService.ensureViewerSnapshot(report, "gate-operator", true))
                .as("게이트는 지났고 재조회가 실패한 것이지 없는 보고서가 아니다")
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getExceptionMessage()).isNotEqualTo(ExceptionMessage.NOT_FOUND));
        assertThatThrownBy(() -> reportService.ensureViewerSnapshot(report, "gate-operator", false))
                .as("일반 사용자 폭이면 받는 사람이 아닌 사람에게 보고서가 없다")
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_FOUND));
    }

    @Test
    void universeWithoutShapingRulesDoesNotReexecute() {
        stand("norls-owner", UserFixtures.OPERATOR_ROLES, UNIVERSE);
        stand("norls-peer", Set.of(), UNIVERSE);
        Long reportId = given("규칙 없는 범위의 보고서", "norls-owner");
        crudService.share(reportId, "norls-owner");
        em.flush();
        em.clear();

        Report report = reportRepository.findById(reportId).orElseThrow();
        assertThat(crudService.needsViewerExecution(report, "norls-peer"))
                .as("누가 돌려도 같은 행이 나오는 배포에서는 재실행이 비용만 남긴다")
                .isFalse();
        assertThat(crudService.needsViewerExecution(report, "norls-owner"))
                .as("소유자는 언제나 자기 칸을 읽는다")
                .isFalse();
        assertThat(crudService.list(ReportActor.owner("norls-peer")))
                .singleElement()
                .satisfies(item -> assertThat(item.getAccess().reexecuted())
                        .as("화면이 세우는 문장도 같은 판정을 쓴다")
                        .isFalse());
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

    private static List<String> firstColumnValues(List<DatasetInfo> datasets) {
        List<String> out = new ArrayList<>();
        for (DatasetInfo ds : datasets) {
            if (ds == null || ds.getRawData() == null) continue;
            for (Object[] row : ds.getRawData().rows()) {
                out.add(String.valueOf(row[0]));
            }
        }
        return out;
    }

    private Long given(String title, String userId) {
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle(title);
        request.setUserQuestion("이 범위의 매출을 보여줘");
        request.setSqlQuery("SELECT 1");
        request.setTemplateSource("<div>view-spec</div>");
        return crudService.save(request, userId).getReportId();
    }

    private void stand(String userId, Set<QuviRole> roles, Long universeId) {
        User user = quviUserRepository.findLive(userId)
                .orElseGet(() -> {
                    User created = quviUserRepository.saveAndFlush(User.builder()
                            .userId(userId).userPwd("pw").userNm(userId).build());
                    UserFixtures.grant(userRoleRepository, userId, roles);
                    return created;
                });
        user.assignUniverse(universeId);
        quviUserRepository.saveAndFlush(user);
        em.flush();
    }
}
