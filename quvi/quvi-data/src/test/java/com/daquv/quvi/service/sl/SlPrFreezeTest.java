package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlBranchService;
import com.daquv.quvi.service.sl.branch.SlReviewService;
import com.daquv.quvi.repository.UserRoleRepository;
import org.springframework.security.core.context.SecurityContextHolder;
import org.junit.jupiter.api.AfterEach;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.fixture.SlReviewFixtures;
import com.daquv.quvi.dto.sl.SlTableDto;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.PrSelectedEntryRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — PR 이 열린 branch 는 편집할 수 없다 — PR 을 여는 것이 곧 그 branch 의
 *          freeze 이고, 취소 → 편집 → 재 open 이 유일한 편집 재개 경로다. 종전에는 편집 차단이 active main 에만 걸려 있어 리뷰 중 branch 수정이 통과했고,
 *          그 결과 승인자가 검토한 것과 다른 것이 반영될 수 있었다.
 *
 *          취소는 PR 이 열려 있을 때만 선다 — 판정한 뒤 그사이 merge 되거나 닫혔으면 취소가 거절되어, merge 된 branch 나
 *          닫힌 PR 이 편집할 수 있는 branch 로 덮이지 않고 선택 집합도 남는다. 이름 편집과 PR 열기도 판정한 상태가
 *          그대로일 때만 선다 — 그사이 열린 PR 을 이름 편집이 편집할 수 있는 branch 로 덮지 않고, PR 열기가 그사이의
 *          이름 편집을 옛 이름으로 덮지 않는다. 사람이 닫는 것과 rebase 의 기준 이동도 같다 — 그사이 열린 PR 을
 *          닫힌 branch 나 PR 칸이 빈 branch 로 덮지 않는다. 지우기도 같다 — 그사이 열린 PR 이
 *          판정 기록과 함께 지워지지 않는다. 내용 편집과 되돌리기도 같다 — 그사이 PR 이 열렸으면 쓰기 전에 거절된다.
 *
 *          merge 무회귀 케이스를 같은 클래스에 두는 이유: freeze 를 거는 write 게이트가 merge 경로까지
 *          막아버리면 PR 기능 자체가 죽는다. "막아야 할 것만 막혔다" 를 한 자리에서 잠근다.
 *
 * Rule: SV-C13, SV-C14, SV-I5, SV-I10, SV-I23
 */
@DisplayName("SL PR freeze — PR이 열린 branch는 편집 불가")
class SlPrFreezeTest extends BaseSlIntegrationTest {

    @AfterEach
    void leaveTheApprover() {
        SecurityContextHolder.clearContext();
    }

    @Autowired private UserRepository userRepository;
    @Autowired private UserRoleRepository userRoleRepository;

    @Autowired private SlReviewService reviewService;

    @Autowired private SlVersionService versionService;
    @Autowired private SlBranchService branchService;
    @Autowired private SemanticLayerService semanticLayerService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private PrSelectedEntryRepository prSelectedEntryRepository;
    @Autowired private EntityManager em;

    private static final Integer DB_CONN_ID = 1;


    /** main + branch 를 만들고, branch 에 model 하나를 추가한 뒤 그 diff 항목 키를 돌려준다. */
    private LayerVersion branchWithOneAddedTable(String branchName, String tableName) {
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        LayerVersion branch = versionService.createBranchForUniverse(universeIdFor(DB_CONN_ID), branchName, "msg", "tester");
        tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name(tableName)
                .tableName(tableName)
                .build());
        return branch;
    }

    private SlTableDto tableDto(String tableName) {
        SlTableDto dto = new SlTableDto();
        dto.setName(tableName);
        dto.setTableName(tableName);
        return dto;
    }

    @Test
    @DisplayName("PR이 열린 branch에 model 생성 시도 → PR_OPEN_VERSION_NOT_WRITABLE")
    void createTable_onPrOpenBranch_rejected() {
        // Given: PR 이 열린 branch
        LayerVersion branch = branchWithOneAddedTable("feat-freeze", "t_a");
        versionService.openPullRequest(branch.getVersionId(), "PR", "desc", List.of(tableKey(DB_CONN_ID, "t_a")));

        // When / Then: 편집이 거부되고, 메시지가 다음 행동(PR 취소)을 지시한다
        assertThatThrownBy(() ->
                semanticLayerService.createTable(branch.getVersionId(), tableDto("t_new")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining(ExceptionMessage.PR_OPEN_VERSION_NOT_WRITABLE.getMessage());
    }

    @Test
    @DisplayName("PR 선택 항목에 null·빈 값이 섞이면 저장 칸에서 터지지 않고 입력 오류로 거절된다")
    void openPr_withNullOrBlankSelectedKey_rejectedAsInvalidInput() {
        LayerVersion branch = branchWithOneAddedTable("feat-blank-key", "t_a");
        Long id = branch.getVersionId();
        String key = tableKey(DB_CONN_ID, "t_a");

        assertThatThrownBy(() -> versionService.openPullRequest(id, "PR", "desc", Arrays.asList(key, null)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("빈 값");
        assertThatThrownBy(() -> versionService.openPullRequest(id, "PR", "desc", List.of(key, " ")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("빈 값");
        assertThat(versionRepository.findById(id).orElseThrow().getStatus()).isEqualTo(LayerVersionStatus.ACTIVE);
        assertThat(prSelectedEntryRepository.findByVersionId(id)).isEmpty();
    }

    @Test
    @DisplayName("PR 취소 후에는 같은 branch 편집이 재개된다")
    void createTable_afterCancel_allowed() {
        // Given
        LayerVersion branch = branchWithOneAddedTable("feat-cancel", "t_a");
        versionService.openPullRequest(branch.getVersionId(), "PR", "desc", List.of(tableKey(DB_CONN_ID, "t_a")));

        // When
        versionService.cancelPullRequest(branch.getVersionId());

        // Then: freeze 해제 — 편집 가능
        assertThatCode(() -> semanticLayerService.createTable(branch.getVersionId(), tableDto("t_new")))
                .doesNotThrowAnyException();
        assertThat(versionRepository.findById(branch.getVersionId()).orElseThrow().getStatus())
                .isEqualTo(LayerVersionStatus.ACTIVE);
    }

    // 다른 instance 의 커밋을 흉내 낸다 — 서비스가 영속성 컨텍스트에 남은 PR_OPEN 사본을 읽게 두고 DB 행만 바꾼다.
    private void leaveOpenStateBehindTheServicesBack(Long id, LayerVersionStatus status) {
        em.flush();
        em.clear();
        assertThat(versionRepository.findById(id).orElseThrow().getStatus()).isEqualTo(LayerVersionStatus.PR_OPEN);
        em.createQuery("UPDATE LayerVersion v SET v.status = :status WHERE v.versionId = :id")
                .setParameter("status", status)
                .setParameter("id", id)
                .executeUpdate();
    }

    @Test
    @DisplayName("그사이 merge 된 PR 은 취소되지 않는다 — MERGED 가 편집 가능한 branch 로 덮이지 않는다")
    void cancel_afterMergeInTheMeantime_rejected() {
        LayerVersion branch = branchWithOneAddedTable("feat-cancel-race-merged", "t_a");
        Long id = branch.getVersionId();
        versionService.openPullRequest(id, "PR", "desc", List.of(tableKey(DB_CONN_ID, "t_a")));
        leaveOpenStateBehindTheServicesBack(id, LayerVersionStatus.MERGED);

        assertThatThrownBy(() -> versionService.cancelPullRequest(id))
                .isInstanceOf(BusinessException.class);

        em.clear();
        LayerVersion after = versionRepository.findById(id).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(LayerVersionStatus.MERGED);
        assertThat(after.getPrTitle()).isEqualTo("PR");
        assertThat(prSelectedEntryRepository.findByVersionId(id)).hasSize(1);
    }

    @Test
    @DisplayName("그사이 닫힌 PR 은 취소되지 않는다 — CLOSED 가 편집 가능한 branch 로 덮이지 않는다")
    void cancel_afterDeclineInTheMeantime_rejected() {
        LayerVersion branch = branchWithOneAddedTable("feat-cancel-race-closed", "t_a");
        Long id = branch.getVersionId();
        versionService.openPullRequest(id, "PR", "desc", List.of(tableKey(DB_CONN_ID, "t_a")));
        leaveOpenStateBehindTheServicesBack(id, LayerVersionStatus.CLOSED);

        assertThatThrownBy(() -> versionService.cancelPullRequest(id))
                .isInstanceOf(BusinessException.class);

        em.clear();
        assertThat(versionRepository.findById(id).orElseThrow().getStatus()).isEqualTo(LayerVersionStatus.CLOSED);
        assertThat(prSelectedEntryRepository.findByVersionId(id)).hasSize(1);
    }

    // 다른 instance 의 커밋을 흉내 낸다 — 서비스가 영속성 컨텍스트에 남은 ACTIVE 사본을 읽게 두고 DB 행만 바꾼다.
    private void changeActiveBranchBehindTheServicesBack(Long id, String jpqlSet) {
        em.flush();
        em.clear();
        assertThat(versionRepository.findById(id).orElseThrow().getStatus()).isEqualTo(LayerVersionStatus.ACTIVE);
        em.createQuery("UPDATE LayerVersion v SET " + jpqlSet + " WHERE v.versionId = :id")
                .setParameter("id", id)
                .executeUpdate();
    }

    @Test
    @DisplayName("그사이 PR 이 열린 branch 는 이름을 못 바꾼다 — 얼린 branch 가 PR 없는 편집 가능한 branch 로 덮이지 않는다")
    void rename_afterPrOpenedInTheMeantime_rejected() {
        LayerVersion branch = branchWithOneAddedTable("feat-rename-race", "t_a");
        Long id = branch.getVersionId();
        changeActiveBranchBehindTheServicesBack(id,
                "v.status = com.daquv.quvi.entity.LayerVersionStatus.PR_OPEN, v.prTitle = 'PR', v.prOpenedBy = 'opener'");

        assertThatThrownBy(() -> versionService.updateBranch(id, "feat-renamed", "msg"))
                .isInstanceOf(BusinessException.class);

        em.clear();
        LayerVersion after = versionRepository.findById(id).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(LayerVersionStatus.PR_OPEN);
        assertThat(after.getBranchName()).isEqualTo("feat-rename-race");
        assertThat(after.getPrTitle()).isEqualTo("PR");
        assertThat(after.getPrOpenedBy()).isEqualTo("opener");
    }

    @Test
    @DisplayName("그사이 PR 이 열린 branch 는 사람이 닫지 못한다 — 열린 PR 이 decline 없이 닫힌 branch 로 덮이지 않는다")
    void close_afterPrOpenedInTheMeantime_rejected() {
        LayerVersion branch = branchWithOneAddedTable("feat-close-race", "t_a");
        Long id = branch.getVersionId();
        changeActiveBranchBehindTheServicesBack(id,
                "v.status = com.daquv.quvi.entity.LayerVersionStatus.PR_OPEN, v.prTitle = 'PR', v.prOpenedBy = 'opener'");

        assertThatThrownBy(() -> versionService.closeBranch(id, "closer"))
                .isInstanceOf(BusinessException.class);

        em.clear();
        LayerVersion after = versionRepository.findById(id).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(LayerVersionStatus.PR_OPEN);
        assertThat(after.getPrTitle()).isEqualTo("PR");
        assertThat(after.getClosedBy()).isNull();
    }

    @Test
    @DisplayName("그사이 PR 이 열린 branch 는 지우지 못한다 — 열린 PR 이 판정 기록과 함께 지워지지 않는다")
    void delete_afterPrOpenedInTheMeantime_rejected() {
        LayerVersion branch = branchWithOneAddedTable("feat-delete-race", "t_a");
        Long id = branch.getVersionId();
        changeActiveBranchBehindTheServicesBack(id,
                "v.status = com.daquv.quvi.entity.LayerVersionStatus.PR_OPEN, v.prTitle = 'PR', v.prOpenedBy = 'opener'");

        assertThatThrownBy(() -> versionService.deleteVersion(id))
                .isInstanceOf(BusinessException.class);

        em.clear();
        LayerVersion after = versionRepository.findById(id).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(LayerVersionStatus.PR_OPEN);
        assertThat(tableRepository.findByVersionIdOrderByNameAsc(id)).hasSize(1);
    }

    @Test
    @DisplayName("그사이 PR 이 열린 branch 는 rebase 의 기준 이동으로 덮이지 않는다")
    void rebase_afterPrOpenedInTheMeantime_rejected() {
        LayerVersion branch = branchWithOneAddedTable("feat-rebase-race", "t_a");
        Long id = branch.getVersionId();
        Long oldBase = branch.getSourceVersionId();
        // main 을 한 칸 전진시켜 기준 이동이 일어나게 한다.
        branchService.advanceMain(universeIdFor(DB_CONN_ID), "advance", "tester");
        changeActiveBranchBehindTheServicesBack(id,
                "v.status = com.daquv.quvi.entity.LayerVersionStatus.PR_OPEN, v.prTitle = 'PR', v.prOpenedBy = 'opener'");

        assertThatThrownBy(() -> versionService.rebaseBranch("tester", id, null))
                .isInstanceOf(BusinessException.class);

        em.clear();
        LayerVersion after = versionRepository.findById(id).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(LayerVersionStatus.PR_OPEN);
        assertThat(after.getPrTitle()).isEqualTo("PR");
        assertThat(after.getSourceVersionId()).isEqualTo(oldBase);
    }

    @Test
    @DisplayName("그사이 PR 이 열린 branch 에는 편집도 되돌리기도 쓰지 못한다 — 편집을 시작할 때 읽은 ACTIVE 로 통과하지 않는다")
    void editAndDiscard_afterPrOpenedInTheMeantime_rejected() {
        LayerVersion branch = branchWithOneAddedTable("feat-edit-race", "t_a");
        Long id = branch.getVersionId();
        changeActiveBranchBehindTheServicesBack(id,
                "v.status = com.daquv.quvi.entity.LayerVersionStatus.PR_OPEN, v.prTitle = 'PR', v.prOpenedBy = 'opener'");

        assertThatThrownBy(() -> semanticLayerService.createTable(id, tableDto("t_new")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> versionService.discardBranchChanges("tester", id, List.of(tableKey(DB_CONN_ID, "t_a"))))
                .isInstanceOf(BusinessException.class);

        em.clear();
        assertThat(tableRepository.findByVersionIdOrderByNameAsc(id))
                .extracting(SemanticTable::getTableName).containsExactly("t_a");
    }

    @Test
    @DisplayName("PR 열기는 그사이 바뀐 이름을 옛 이름으로 덮지 않는다")
    void openPr_afterRenameInTheMeantime_keepsTheNewName() {
        LayerVersion branch = branchWithOneAddedTable("feat-open-race", "t_a");
        Long id = branch.getVersionId();
        changeActiveBranchBehindTheServicesBack(id, "v.branchName = 'feat-open-race-renamed', v.message = 'renamed'");

        LayerVersion opened = versionService.openPullRequest(id, "PR", "desc", List.of(tableKey(DB_CONN_ID, "t_a")));

        assertThat(opened.getStatus()).isEqualTo(LayerVersionStatus.PR_OPEN);
        em.clear();
        LayerVersion after = versionRepository.findById(id).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(LayerVersionStatus.PR_OPEN);
        assertThat(after.getBranchName()).isEqualTo("feat-open-race-renamed");
        assertThat(after.getMessage()).isEqualTo("renamed");
        assertThat(after.getPrTitle()).isEqualTo("PR");
    }

    @Test
    @DisplayName("freeze가 merge 경로는 막지 않는다 — PR merge가 정상 반영된다")
    void mergePullRequest_notBlockedByFreeze() {
        // Given
        LayerVersion branch = branchWithOneAddedTable("feat-merge", "t_a");
        versionService.openPullRequest(branch.getVersionId(), "PR", "desc", List.of(tableKey(DB_CONN_ID, "t_a")));

        // When: merge 는 write 게이트를 타지 않는 경로(diff 적용/version copy)로 동작해야 한다
        SlReviewFixtures.approveAsApprover(userRepository, userRoleRepository, reviewService,
                universeIdFor(DB_CONN_ID), branch.getVersionId());
        LayerVersion newMain = versionService.mergePullRequest("tester", branch.getVersionId());

        // Then
        assertThat(tableRepository.findByVersionIdOrderByNameAsc(newMain.getVersionId()))
                .extracting(SemanticTable::getTableName)
                .contains("t_a");
    }

    @Test
    @DisplayName("active main 편집 거부는 그대로 유지된다 (기존 계약 회귀 방지)")
    void createTable_onActiveMain_stillRejected() {
        // Given
        LayerVersion main = versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");

        // When / Then
        assertThatThrownBy(() ->
                semanticLayerService.createTable(main.getVersionId(), tableDto("t_x")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining(ExceptionMessage.MAIN_VERSION_NOT_WRITABLE.getMessage());
    }
}
