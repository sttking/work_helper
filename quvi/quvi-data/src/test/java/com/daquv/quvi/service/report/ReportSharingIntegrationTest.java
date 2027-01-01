package com.daquv.quvi.service.report;

import com.daquv.quvi.fixture.UserFixtures;
import java.util.Set;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.savedsql.SavedSqlDetailResponse;
import com.daquv.quvi.dto.report.ReportDetailResponse;
import com.daquv.quvi.dto.report.ReportSaveRequest;
import com.daquv.quvi.dto.report.ReportShareCandidate;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.ReportVisibility;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.DashboardConfigRepository;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.TextStoreService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 범위에 공유된 보고서는 그 범위에 선 사람 전부에게 <b>읽기로</b> 보이고,
 * 고치고 지우고 갱신하는 것은 소유자와 <b>운영자</b>뿐이다. 같은 등급의 남이 고치려면 자기 것으로
 * 복사해 간다. 공유를 여는 것은 운영자만 하되 <b>남의 보고서도 제자리에서</b> 올리고(소유자는
 * 바뀌지 않는다), 내리는 것은 소유자도 한다. 지정 공유는 소유자가 직접 열고, 지정한 같은 범위의
 * 계정에게만 읽기로 보인다 — 같은 범위라도 지정되지 않은 사람에게는 없는 것이다.
 *
 * <p>축이 둘이라는 것을 함께 잠근다 — <b>공유</b>는 읽는 폭만 넓히고, <b>등급</b>은 읽기와 쓰기를
 * 같이 넓힌다. 하나로 접으면 둘 중 하나가 깨진다: 공유가 쓰기까지 열리면 남이 내 보고서를 말없이
 * 바꾸고, 등급이 읽기만 열리면 운영자가 열어 놓고 못 고친다(고객이 못 하는 편집을 대신 해 주는
 * 자리가 사라진다).
 *
 * <p>받는 사람에 더할 때는 새로 더하는 계정만 범위를 묻는다 — 받은 뒤 다른 범위로 옮겨 간 사람이 새 계정을 막지 않는다.
 *
 * <p>읽기로 연 사람도 데이터셋 창에서 그 데이터셋의 템플릿과 파라미터를 읽는다 — 고치는 입구만 닫힌다.
 *
 * Rule: AR-C7, CR-A2, CR-C29, CR-C37, CR-I7, CR-I25, CR-I26, CR-I27, CR-I29
 */
class ReportSharingIntegrationTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 920_601L;
    private static final Long OTHER_UNIVERSE = 920_602L;

    @Autowired private ReportCrudService crudService;
    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private ReportService reportService;
    @Autowired private ReportExportImportService exportImportService;
    @Autowired private DashboardService dashboardService;
    @Autowired private ReportRepository reportRepository;
    @Autowired private DashboardConfigRepository dashboardConfigRepository;
    @Autowired private UserRepository quviUserRepository;
    @Autowired private SavedSqlRepository savedSqlRepository;
    @Autowired private TextStoreService textStoreService;
    @PersistenceContext private EntityManager em;

    @Test
    void sharedReportIsVisibleToEveryoneInThatUniverseOnly() {
        stand("report-admin", UserFixtures.OPERATOR_ROLES, UNIVERSE);
        stand("report-peer", Set.of(), UNIVERSE);
        stand("report-outsider", Set.of(), OTHER_UNIVERSE);

        Long reportId = given("월별 매출 보고서", "report-admin");
        crudService.share(reportId, "report-admin");
        em.flush();
        em.clear();

        assertThat(crudService.list(ReportActor.owner("report-peer")))
                .as("같은 범위에 선 사람에게는 보인다")
                .singleElement()
                .satisfies(item -> {
                    assertThat(item.getReportId()).isEqualTo(reportId);
                    assertThat(item.getAccess().shared()).isTrue();
                    assertThat(item.getAccess().mine()).as("남이 올린 것이다").isFalse();
                    assertThat(item.getAccess().ownerName()).isEqualTo("report-admin");
                });

        assertThat(crudService.list(ReportActor.owner("report-outsider")))
                .as("다른 범위에는 넘어가지 않는다").isEmpty();

        assertThat(crudService.list(ReportActor.owner("report-admin")))
                .as("올린 사람에게는 자기 것으로 보인다")
                .singleElement()
                .satisfies(item -> {
                    assertThat(item.getAccess().shared()).isTrue();
                    assertThat(item.getAccess().mine()).isTrue();
                    assertThat(item.getAccess().ownerName()).as("내 것에 내 이름을 붙이지 않는다").isNull();
                });
    }

    @Test
    void personalReportIsInvisibleToPeersAndOpenToOperators() {
        stand("report-hidden", Set.of(), UNIVERSE);
        stand("report-peer0", Set.of(), UNIVERSE);
        stand("report-boss", UserFixtures.DEPLOYMENT_ADMIN_ROLES, UNIVERSE);

        Long reportId = given("혼자 보는 것", "report-hidden");
        em.flush();
        em.clear();

        assertThat(crudService.list(ReportActor.owner("report-peer0")))
                .as("같은 등급의 남에게 남의 개인 보고서는 없는 것이다").isEmpty();
        assertThatThrownBy(() -> crudService.getDetail(reportId, ReportActor.owner("report-peer0")))
                .isInstanceOf(BusinessException.class);

        assertThat(crudService.list(ReportActor.operator("report-boss")))
                .as("운영자에게는 대신 고쳐 줄 대상으로 온다")
                .singleElement()
                .satisfies(item -> {
                    assertThat(item.getAccess().mine()).isFalse();
                    assertThat(item.getAccess().shared()).as("공유된 것이 아니다 — 등급이 연 것이다").isFalse();
                    assertThat(item.getAccess().writable()).isTrue();
                });
        assertThat(crudService.getDetail(reportId, ReportActor.operator("report-boss")).getAccess().writable())
                .as("남의 것이면서 고칠 수 있는 화면")
                .isTrue();

        assertThatThrownBy(() -> crudService.unshare(reportId, "report-boss"))
                .as("내릴 것이 없다 — 이미 개인인 보고서는 내리기 표면에서 없는 것이다")
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void operatorEditsInTheOwnersSeat() {
        stand("report-owner4", Set.of(), UNIVERSE);
        stand("report-boss4", UserFixtures.OPERATOR_ROLES, UNIVERSE);

        Long reportId = given("고객이 만든 보고서", "report-owner4");
        em.flush();
        em.clear();

        crudService.updateTitle(reportId, ReportActor.operator("report-boss4"), "운영자가 고친 제목");
        em.flush();
        em.clear();

        Report row = reportRepository.findById(reportId).orElseThrow();
        assertThat(row.getTitle()).isEqualTo("운영자가 고친 제목");
        assertThat(row.getUserId())
                .as("대리 편집은 소유자를 바꾸지 않는다 — 고쳐 주는 것이지 가져오는 것이 아니다")
                .isEqualTo("report-owner4");
        assertThat(crudService.list(ReportActor.owner("report-owner4")))
                .as("소유자의 목록에 그대로 남는다")
                .singleElement()
                .satisfies(item -> assertThat(item.getAccess().mine()).isTrue());

        assertThatThrownBy(() -> crudService.updateTitle(reportId, ReportActor.owner("report-boss4"), "등급 없이"))
                .as("등급을 세우지 않은 호출은 소유자만 지나간다")
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void sharingWidensReadingNotWriting() {
        stand("report-admin2", UserFixtures.OPERATOR_ROLES, UNIVERSE);
        stand("report-peer2", Set.of(), UNIVERSE);

        Long reportId = given("공용 보고서", "report-admin2");
        crudService.share(reportId, "report-admin2");
        em.flush();
        em.clear();

        ReportDetailResponse seen = crudService.getDetail(reportId, ReportActor.owner("report-peer2"));
        assertThat(seen.getTitle()).as("열어서 읽을 수는 있다").isEqualTo("공용 보고서");
        assertThat(seen.getAccess().mine()).isFalse();
        assertThat(seen.getAccess().ownerName()).isEqualTo("report-admin2");
        assertThat(crudService.list(ReportActor.owner("report-peer2")))
                .filteredOn(item -> reportId.equals(item.getReportId()))
                .singleElement()
                .satisfies(item -> assertThat(item.getAccess()).as("목록 행과 상세가 같은 소유·공유 축을 말한다")
                        .isEqualTo(seen.getAccess()));

        assertThatThrownBy(() -> crudService.updateTitle(reportId, ReportActor.owner("report-peer2"), "바꿔치기"))
                .as("남이 공유물의 이름을 갈아 끼울 수 없다")
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> crudService.delete(reportId, ReportActor.owner("report-peer2")))
                .as("남이 공유물을 지울 수 없다")
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> reportService.refresh(reportId, "report-peer2"))
                .as("남이 공유물의 스냅샷을 자기 권한으로 덮어쓸 수 없다")
                .isInstanceOf(BusinessException.class);

        em.clear();
        assertThat(reportRepository.findById(reportId))
                .get()
                .extracting(Report::getTitle)
                .isEqualTo("공용 보고서");
    }

    @Test
    void onlyManagersOpenTheSharedList() {
        stand("report-plain", Set.of(), UNIVERSE);

        Long reportId = given("내 것", "report-plain");
        em.flush();

        assertThatThrownBy(() -> crudService.share(reportId, "report-plain"))
                .as("등급이 없는 사람은 공용 목록에 밀어 올릴 수 없다")
                .isInstanceOf(BusinessException.class);

        em.clear();
        assertThat(reportRepository.findById(reportId))
                .get()
                .extracting(Report::resolveVisibility)
                .isEqualTo(ReportVisibility.PERSONAL);
    }

    @Test
    void managerTakesDownAndCanAlsoDeleteSomeoneElsesReport() {
        stand("report-owner", UserFixtures.OPERATOR_ROLES, UNIVERSE);
        stand("report-boss2", UserFixtures.DEPLOYMENT_ADMIN_ROLES, UNIVERSE);

        Long reportId = given("올려둔 것", "report-owner");
        crudService.share(reportId, "report-owner");
        em.flush();

        crudService.unshare(reportId, "report-boss2");
        em.flush();
        em.clear();

        assertThat(crudService.list(ReportActor.owner("report-boss2")))
                .as("내려가면 공용 목록에서 사라진다").isEmpty();
        assertThat(crudService.list(ReportActor.owner("report-owner")))
                .as("행은 소유자의 개인 보고서로 남는다")
                .singleElement()
                .satisfies(item -> assertThat(item.getAccess().shared()).isFalse());

        assertThatThrownBy(() -> crudService.delete(reportId, ReportActor.owner("report-boss2")))
                .as("등급을 세우지 않은 호출은 소유자만 지나간다")
                .isInstanceOf(BusinessException.class);

        crudService.delete(reportId, ReportActor.operator("report-boss2"));
        em.flush();
        em.clear();
        assertThat(reportRepository.findById(reportId))
                .as("운영자는 남의 보고서를 치울 수 있다 — 대리 편집과 같은 축이다")
                .isEmpty();
    }

    @Test
    void operatorSharesSomeoneElsesReportInPlace() {
        stand("report-cust6", Set.of(), UNIVERSE);
        stand("report-boss6", UserFixtures.OPERATOR_ROLES, UNIVERSE);
        stand("report-peer6", Set.of(), UNIVERSE);

        Long reportId = given("고객이 만든 보고서", "report-cust6");
        em.flush();
        em.clear();

        crudService.share(reportId, "report-boss6");
        em.flush();
        em.clear();

        assertThat(reportRepository.findById(reportId))
                .get()
                .extracting(Report::getUserId)
                .as("올려 주는 것은 가져오는 것이 아니다 — 소유자는 그대로다")
                .isEqualTo("report-cust6");
        assertThat(reportRepository.findByUniverseId(UNIVERSE))
                .as("공용에 사본이 따로 서지 않는다 — 행이 하나라 원본과 갈라질 것이 없다")
                .hasSize(1);
        assertThat(crudService.list(ReportActor.owner("report-peer6")))
                .as("범위의 남에게 읽기로 열린다")
                .singleElement()
                .satisfies(item -> {
                    assertThat(item.getAccess().shared()).isTrue();
                    assertThat(item.getAccess().mine()).isFalse();
                    assertThat(item.getAccess().writable()).as("공유는 여전히 읽는 폭만 넓힌다").isFalse();
                });

        // 소유자는 자기가 올리지 못하는 것을 스스로 내릴 수는 있다. 사본으로 올렸다면 없는 길이다 —
        // 공용에 선 것이 자기 행이 아니므로 그 사람 손이 닿지 않는다.
        crudService.unshare(reportId, "report-cust6");
        em.flush();
        em.clear();
        assertThat(reportRepository.findById(reportId))
                .get()
                .extracting(Report::resolveVisibility)
                .isEqualTo(ReportVisibility.PERSONAL);
    }

    @Test
    void copyingSharedReportMakesItMine() {
        stand("report-admin3", UserFixtures.OPERATOR_ROLES, UNIVERSE);
        stand("report-peer3", Set.of(), UNIVERSE);

        Long sourceId = given("함께 보는 보고서", "report-admin3");
        crudService.share(sourceId, "report-admin3");
        em.flush();
        em.clear();

        Long copyId = exportImportService.copyReport(sourceId, "report-peer3");
        em.flush();
        em.clear();

        assertThat(copyId).isNotEqualTo(sourceId);
        Report copy = reportRepository.findById(copyId).orElseThrow();
        assertThat(copy.getUserId()).as("사본의 주인은 복사한 사람이다").isEqualTo("report-peer3");
        assertThat(copy.getTitle()).isEqualTo("함께 보는 보고서 (사본)");
        assertThat(copy.resolveVisibility())
                .as("사본은 개인 것으로 태어난다 — 공유는 승계되지 않는다")
                .isEqualTo(ReportVisibility.PERSONAL);

        // 사본은 이제 자기 것이라 이름을 고칠 수 있다. 원본은 그대로다.
        crudService.updateTitle(copyId, ReportActor.owner("report-peer3"), "내 보고서");
        em.flush();
        em.clear();
        assertThat(reportRepository.findById(sourceId))
                .get().extracting(Report::getTitle).isEqualTo("함께 보는 보고서");
    }

    @Test
    void othersPersonalReportCannotBeCopied() {
        stand("report-hidden2", Set.of(), UNIVERSE);
        stand("report-thief", UserFixtures.DEPLOYMENT_ADMIN_ROLES, UNIVERSE);

        Long reportId = given("혼자 보는 것", "report-hidden2");
        em.flush();
        em.clear();

        assertThatThrownBy(() -> exportImportService.copyReport(reportId, "report-thief"))
                .as("공유되지 않은 남의 보고서는 복사로도 새지 않는다")
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void sharedReportCanBeSomeoneElsesHomeReport() {
        stand("report-admin4", UserFixtures.OPERATOR_ROLES, UNIVERSE);
        stand("report-peer4", Set.of(), UNIVERSE);

        Long reportId = given("범위 공용 홈", "report-admin4");
        crudService.share(reportId, "report-admin4");
        em.flush();
        em.clear();

        dashboardService.setDashboard("report-peer4", reportId);
        em.flush();
        em.clear();

        assertThat(dashboardService.getDashboard("report-peer4"))
                .get().extracting(c -> c.getReportId()).isEqualTo(reportId);
    }

    @Test
    void personalReportCannotBecomeSomeoneElsesHomeReport() {
        stand("report-hidden3", Set.of(), UNIVERSE);
        stand("report-peer5", Set.of(), UNIVERSE);

        Long reportId = given("혼자 보는 것", "report-hidden3");
        em.flush();
        em.clear();

        assertThatThrownBy(() -> dashboardService.setDashboard("report-peer5", reportId))
                .isInstanceOf(BusinessException.class);
        assertThat(dashboardConfigRepository.findByUserIdAndUniverseId("report-peer5", UNIVERSE))
                .isEmpty();
    }

    @Test
    void ownerSharesToNamedAccountsOnly() {
        stand("report-planner", Set.of(), UNIVERSE);
        stand("report-sales", Set.of(), UNIVERSE);
        stand("report-hr", Set.of(), UNIVERSE);

        Long reportId = given("경영계획 보고서", "report-planner");
        assertThat(crudService.shareToUsers(reportId, List.of(" report-sales ", "report-sales", "report-planner"),
                ReportActor.owner("report-planner")))
                .as("소유자가 운영자 등급 없이 연다 — 공백·중복·자기 자신은 빠진다")
                .containsExactly("report-sales");
        em.flush();
        em.clear();

        assertThat(crudService.list(ReportActor.owner("report-sales")))
                .as("지정한 사람에게는 읽기로 보인다")
                .singleElement()
                .satisfies(item -> {
                    assertThat(item.getAccess().shared()).isTrue();
                    assertThat(item.getAccess().shareScope()).isEqualTo("USERS");
                    assertThat(item.getAccess().mine()).isFalse();
                    assertThat(item.getAccess().writable()).isFalse();
                });
        assertThat(crudService.getDetail(reportId, ReportActor.owner("report-sales")).getTitle()).isEqualTo("경영계획 보고서");
        assertThatThrownBy(() -> crudService.updateTitle(reportId, ReportActor.owner("report-sales"), "바꿈"))
                .as("지정 공유도 읽는 폭만 넓힌다")
                .isInstanceOf(BusinessException.class);

        assertThat(crudService.list(ReportActor.owner("report-hr")))
                .as("같은 범위라도 지정하지 않은 사람에게는 없는 것이다").isEmpty();
        assertThatThrownBy(() -> crudService.getDetail(reportId, ReportActor.owner("report-hr")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> dashboardService.setDashboard("report-hr", reportId))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> crudService.unshare(reportId, "report-hr"))
                .as("내리기도 없는 보고서로 답한다 — 역할 거절이면 지정 공유된 보고서가 있다는 것이 샌다")
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.NOT_FOUND));

        dashboardService.setDashboard("report-sales", reportId);
        assertThat(exportImportService.copyReport(reportId, "report-sales"))
                .as("받은 사람은 자기 것으로 복사해 갈 수 있다").isNotNull();
    }

    @Test
    void namedShareRefusesAccountsOutsideTheUniverse() {
        stand("report-planner2", Set.of(), UNIVERSE);
        stand("report-far", Set.of(), OTHER_UNIVERSE);

        Long reportId = given("경영계획 보고서", "report-planner2");

        assertThatThrownBy(() -> crudService.shareToUsers(
                reportId, List.of("report-far", "no-such-account"), ReportActor.owner("report-planner2")))
                .as("범위 밖 계정은 받아 두어도 안 보이므로 저장을 거절한다")
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("report-far")
                .hasMessageContaining("no-such-account");
        em.flush();
        em.clear();
        assertThat(reportRepository.findById(reportId))
                .get().extracting(Report::resolveVisibility).isEqualTo(ReportVisibility.PERSONAL);
    }

    @Test
    void addingIsNotBlockedByARecipientWhoLeftTheUniverse() {
        stand("report-planner9", Set.of(), UNIVERSE);
        stand("report-sales9", Set.of(), UNIVERSE);
        stand("report-hr9", Set.of(), UNIVERSE);
        stand("report-far9", Set.of(), OTHER_UNIVERSE);

        Long reportId = given("경영계획 보고서", "report-planner9");
        crudService.shareToUsers(reportId, List.of("report-sales9"), ReportActor.owner("report-planner9"));
        stand("report-sales9", Set.of(), OTHER_UNIVERSE);

        assertThat(crudService.shareToUsersAdding(reportId, List.of("report-hr9"), ReportActor.owner("report-planner9")))
                .as("다른 Universe 로 옮겨 간 받는 사람이 새 계정을 막지 않고, 더하기라 그 사람도 닫히지 않는다")
                .containsExactly("report-sales9", "report-hr9");
        assertThatThrownBy(() -> crudService.shareToUsersAdding(
                reportId, List.of("report-far9"), ReportActor.owner("report-planner9")))
                .as("새로 더하는 계정은 여전히 이 Universe 의 계정이어야 한다")
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("report-far9")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("report-sales9"));
    }

    @Test
    void candidatesAreTheAccountsOfTheSameUniverseAndAllOfThemCanBeSaved() {
        stand("report-planner5", Set.of(), UNIVERSE);
        stand("report-sales5", Set.of(), UNIVERSE);
        stand("report-far5", Set.of(), OTHER_UNIVERSE);

        List<String> candidates = crudService.shareCandidates("report-planner5").stream()
                .map(ReportShareCandidate::userId).toList();
        assertThat(candidates)
                .as("고르려면 누가 있는지 알아야 한다 — 같은 범위의 계정이 오고, 자기 자신과 범위 밖은 빠진다")
                .contains("report-sales5")
                .doesNotContain("report-planner5", "report-far5");

        Long reportId = given("경영계획 보고서", "report-planner5");
        assertThat(crudService.shareToUsers(reportId, candidates, ReportActor.owner("report-planner5")))
                .as("목록에서 고른 것은 저장에서 거절되지 않는다")
                .containsExactlyInAnyOrderElementsOf(candidates);
    }

    @Test
    void recipientCannotReshareAndEmptyListOrUnshareClosesIt() {
        stand("report-planner3", Set.of(), UNIVERSE);
        stand("report-sales3", Set.of(), UNIVERSE);
        stand("report-hr3", Set.of(), UNIVERSE);

        Long reportId = given("경영계획 보고서", "report-planner3");
        crudService.shareToUsers(reportId, List.of("report-sales3"), ReportActor.owner("report-planner3"));
        em.flush();
        em.clear();

        assertThatThrownBy(() -> crudService.shareToUsers(
                reportId, List.of("report-hr3"), ReportActor.owner("report-sales3")))
                .as("받는 사람 목록은 고칠 수 있는 사람의 것이다")
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> crudService.unshare(reportId, "report-sales3"))
                .isInstanceOf(BusinessException.class);

        crudService.shareToUsers(reportId, List.of(), ReportActor.owner("report-planner3"));
        em.flush();
        em.clear();
        assertThat(crudService.list(ReportActor.owner("report-sales3"))).as("비우면 개인으로 돌아간다").isEmpty();

        crudService.shareToUsers(reportId, List.of("report-sales3"), ReportActor.owner("report-planner3"));
        crudService.unshare(reportId, "report-planner3");
        em.flush();
        em.clear();
        assertThat(crudService.list(ReportActor.owner("report-sales3"))).isEmpty();
        assertThat(crudService.shareTargets(reportId, ReportActor.owner("report-planner3")))
                .as("내리면 받는 사람 목록도 함께 지워진다").isEmpty();
    }

    @Test
    void universeShareSupersedesNamedTargets() {
        stand("report-admin7", UserFixtures.OPERATOR_ROLES, UNIVERSE);
        stand("report-sales7", Set.of(), UNIVERSE);
        stand("report-hr7", Set.of(), UNIVERSE);

        Long reportId = given("경영계획 보고서", "report-admin7");
        crudService.shareToUsers(reportId, List.of("report-sales7"), ReportActor.operator("report-admin7"));
        crudService.share(reportId, "report-admin7");
        em.flush();
        em.clear();

        assertThat(crudService.list(ReportActor.owner("report-hr7"))).singleElement()
                .satisfies(item -> assertThat(item.getAccess().shareScope()).isEqualTo("UNIVERSE"));

        crudService.unshare(reportId, "report-admin7");
        em.flush();
        em.clear();
        assertThat(crudService.list(ReportActor.owner("report-sales7")))
                .as("범위 공유를 내리면 그 전에 지정했던 사람에게도 닫힌다 — 옛 목록이 되살아나지 않는다")
                .isEmpty();
    }

    @Test
    void readerOfSharedReportReadsTheDatasetsTemplateAndParameters() {
        stand("report-admin8", UserFixtures.OPERATOR_ROLES, UNIVERSE);
        stand("report-peer8", Set.of(), UNIVERSE);
        stand("report-outsider8", Set.of(), OTHER_UNIVERSE);

        SavedSql savedSql = savedSqlRepository.save(
                SavedSql.builder().userId("report-admin8").universeId(UNIVERSE).build());
        String key = String.valueOf(savedSql.getBookmarkId());
        textStoreService.write(TextStoreEntityType.SQL_BOOKMARK, key, "sqlTemplate",
                "SELECT * FROM sales WHERE region = '{{region}}'");
        textStoreService.write(TextStoreEntityType.SQL_BOOKMARK, key, "originalSql",
                "SELECT * FROM sales WHERE region = 'east'");
        ReportSaveRequest request = new ReportSaveRequest();
        request.setTitle("지역별 매출");
        request.setUserQuestion("지역별 매출을 보여줘");
        request.setSqlQuery("SELECT * FROM sales WHERE region = 'east'");
        request.setTemplateSource("<div>view-spec</div>");
        request.setBookmarkId(savedSql.getBookmarkId());
        Long reportId = crudService.save(request, "report-admin8").getReportId();
        crudService.share(reportId, "report-admin8");
        em.flush();
        em.clear();

        SavedSqlDetailResponse read = reportService.datasetBookmark(reportId, 0, "report-peer8", false);
        assertThat(read.getSqlTemplate())
                .as("읽기로만 연 사람도 자리가 표시된 템플릿을 받는다")
                .isEqualTo("SELECT * FROM sales WHERE region = '{{region}}'");

        assertThatThrownBy(() -> reportService.datasetBookmark(reportId, 0, "report-outsider8", false))
                .as("보고서를 못 읽는 사람에게는 없는 것이다")
                .isInstanceOf(BusinessException.class);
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
