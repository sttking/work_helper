package com.daquv.quvi.service.report;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.report.ReportFolderDto;
import com.daquv.quvi.dto.report.ReportFolderView;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Purpose: invariant — 보고서 목록의 폴더는 <b>보는 사람의 것</b>이고, 보고서에는 아무 일도 하지
 * 않는다. 목록에는 남이 범위에 올린 공용 보고서도 함께 뜨므로, 폴더가 보고서에 붙으면 내가 정리한
 * 결과가 남의 목록까지 바꾼다.
 *
 * <p>두 가지를 함께 잠근다. 하나라도 빠지면 "정리" 가 "삭제·공유" 가 된다: 폴더를 지워도 보고서는
 * 배치만 풀린다 · 한 사람의 폴더(와 끌어서 정한 순서)는 다른 사람에게 보이지 않는다. 그리고 보고서
 * 삭제가 남의 칸을 따라가지 않는 대신, 지워진 보고서의 배치는 그 사람의 다음 저장에서 씻긴다.
 *
 * <p>폴더에 넣는 일은 보고서를 여는 일과 같은 게이트를 지난다 — 읽을 수 없는 보고서는 없는 것이므로,
 * 응답에 배치가 남았는지로 남의 보고서가 있는지 알아낼 수 없다.
 *
 * Rule: CR-C36, CR-I23, CR-I27
 */
class ReportFolderIsPersonalTest extends BaseIntegrationTest {

    private static final String ME = "folder-owner";
    private static final String SOMEONE_ELSE = "folder-stranger";

    @Autowired private ReportFolderService folderService;
    @Autowired private TextStoreService textStoreService;
    @Autowired private ReportRepository reportRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserRoleRepository userRoleRepository;

    @BeforeEach
    void standInUniverse() {
        stand(ME, 1L);
        stand(SOMEONE_ELSE, 1L);
    }

    @Test
    void deletingAFolderUnfilesItsReportsInsteadOfLosingThem() {
        String folderId = folderService.create(ME, "월간").getFolders().get(0).getId();
        Long first = report();
        Long second = report();
        folderService.assign(ReportActor.owner(ME), first, folderId, null);
        folderService.assign(ReportActor.owner(ME), second, folderId, null);
        assertThat(folderService.viewOf(ME).getAssign()).hasSize(2);

        ReportFolderView after = folderService.delete(ME, folderId);

        assertThat(after.getFolders()).isEmpty();
        // 배치만 풀린다 — 보고서 행을 건드리는 경로가 이 서비스에 아예 없다.
        assertThat(after.getAssign()).isEmpty();
        assertThat(reportRepository.findExistingIds(List.of(first, second))).containsExactlyInAnyOrder(first, second);
    }

    @Test
    void myFoldersAreInvisibleToOtherPeople() {
        folderService.create(ME, "월간");
        folderService.assign(ReportActor.owner(ME), report(), folderService.viewOf(ME).getFolders().get(0).getId(), null);
        assertThat(folderService.viewOf(ME).getAssign()).hasSize(1);

        assertThat(folderService.viewOf(SOMEONE_ELSE).getFolders()).isEmpty();
        assertThat(folderService.viewOf(SOMEONE_ELSE).getAssign()).isEmpty();
    }

    @Test
    void sameNameTwiceIsRefusedBecauseTheMenuShowsOnlyNames() {
        folderService.create(ME, "월간");

        assertThatThrownBy(() -> folderService.create(ME, " 월간 "))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void assigningToAFolderThatDoesNotExistIsRefused() {
        assertThatThrownBy(() -> folderService.assign(ReportActor.owner(ME), 11L, "nope", null))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void unreadableStoredJsonReadsAsNoFolders() {
        // 읽을 수 없는 칸 하나가 보고서 목록 전체를 못 뜨게 하면 안 된다.
        textStoreService.write(TextStoreEntityType.REPORT_FOLDER, ME, "body", "{ not json");

        assertThat(folderService.viewOf(ME).getFolders()).isEmpty();
    }

    @Test
    void renamingKeepsTheFolderIdSoFiledReportsStayFiled() {
        ReportFolderDto folder = folderService.create(ME, "월간").getFolders().get(0);
        Long reportId = report();
        folderService.assign(ReportActor.owner(ME), reportId, folder.getId(), null);

        ReportFolderView after = folderService.rename(ME, folder.getId(), "분기");

        assertThat(after.getFolders().get(0).getId()).isEqualTo(folder.getId());
        assertThat(after.getAssign()).containsEntry(String.valueOf(reportId), folder.getId());
    }

    @Test
    void aDeletedReportsPlacementWashesOutAtTheNextSave() {
        // 삭제는 남의 칸까지 따라가지 않는다 — 대신 지워진 보고서의 배치가 칸에 영영 남으면 안 된다.
        String folderId = folderService.create(ME, "월간").getFolders().get(0).getId();
        Long kept = report();
        Long deleted = report();
        folderService.assign(ReportActor.owner(ME), kept, folderId, null);
        folderService.assign(ReportActor.owner(ME), deleted, folderId, null);

        reportRepository.deleteById(deleted);
        reportRepository.flush();
        ReportFolderView after = folderService.create(ME, "분기");

        assertThat(after.getAssign()).containsOnlyKeys(String.valueOf(kept));
        assertThat(folderService.viewOf(ME).getAssign()).containsOnlyKeys(String.valueOf(kept));
    }

    @Test
    void myOrderIsInvisibleToOtherPeople() {
        folderService.assign(ReportActor.owner(ME), 12L, null, List.of(12L, 11L));

        assertThat(folderService.viewOf(ME).getOrder()).containsExactly(12L, 11L);
        assertThat(folderService.viewOf(SOMEONE_ELSE).getOrder()).isEmpty();
    }

    @Test
    void reorderingFoldersKeepsFoldersTheScreenDidNotKnow() {
        // 다른 창에서 만든 폴더를 모르는 화면이 순서를 보내도 그 폴더가 사라지면 안 된다.
        String a = folderService.create(ME, "A").getFolders().get(0).getId();
        String b = folderService.create(ME, "B").getFolders().get(1).getId();
        String c = folderService.create(ME, "C").getFolders().get(2).getId();

        ReportFolderView after = folderService.reorderFolders(ME, List.of(b, "gone", a));

        assertThat(after.getFolders()).extracting(ReportFolderDto::getId).containsExactly(b, a, c);
    }

    @Test
    void aReportTheCallerCannotReadIsRefusedLikeAMissingOne() {
        String folderId = folderService.create(SOMEONE_ELSE, "월간").getFolders().get(0).getId();
        Long personal = report();
        Long designatedToOthers = report();
        reportRepository.findById(designatedToOthers).orElseThrow().shareToUsers();
        stand("folder-outsider", 2L);
        Long otherUniverse = reportRepository.save(
                Report.builder().userId("folder-outsider").universeId(2L).title("r").build()).getReportId();
        reportRepository.flush();
        ReportActor stranger = ReportActor.owner(SOMEONE_ELSE);

        Throwable missing = catchThrowable(() -> folderService.assign(stranger, 999_999L, folderId, null));
        assertThat(missing).isInstanceOf(BusinessException.class);
        for (Long unreadable : List.of(personal, designatedToOthers, otherUniverse)) {
            assertThat(catchThrowable(() -> folderService.assign(stranger, unreadable, folderId, null)))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage(missing.getMessage());
        }
        assertThat(folderService.viewOf(SOMEONE_ELSE).getAssign()).isEmpty();
    }

    @Test
    void anOperatorMayFileAnyReportOfTheUniverseButNotOfAnother() {
        stand("folder-boss", 1L, UserFixtures.OPERATOR_ROLES);
        stand("folder-outsider", 2L);
        String folderId = folderService.create("folder-boss", "월간").getFolders().get(0).getId();
        Long mine = report();
        Long otherUniverse = reportRepository.save(
                Report.builder().userId("folder-outsider").universeId(2L).title("r").build()).getReportId();
        ReportActor boss = ReportActor.operator("folder-boss");

        assertThat(folderService.assign(boss, mine, folderId, null).getAssign()).containsKey(String.valueOf(mine));
        assertThatThrownBy(() -> folderService.assign(boss, otherUniverse, folderId, null))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void takingAReportOutOfAFolderAsksNothingAboutIt() {
        // 지워졌거나 더는 못 읽는 보고서의 배치도 풀려야 한다.
        String folderId = folderService.create(ME, "월간").getFolders().get(0).getId();
        Long reportId = report();
        folderService.assign(ReportActor.owner(ME), reportId, folderId, null);
        reportRepository.deleteById(reportId);
        reportRepository.flush();

        assertThat(folderService.assign(ReportActor.owner(ME), reportId, null, null).getAssign()).isEmpty();
    }

    private void stand(String userId, Long universeId) {
        stand(userId, universeId, Set.of());
    }

    private void stand(String userId, Long universeId, Set<QuviRole> roles) {
        User user = userRepository.findLive(userId).orElseGet(() -> {
            User created = userRepository.saveAndFlush(User.builder().userId(userId).userPwd("pw").userNm(userId).build());
            UserFixtures.grant(userRoleRepository, userId, roles);
            return created;
        });
        user.assignUniverse(universeId);
        userRepository.saveAndFlush(user);
    }

    private Long report() {
        return reportRepository.save(Report.builder().userId(ME).universeId(1L).title("r").build()).getReportId();
    }
}
