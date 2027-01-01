package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlBranchService;
import com.daquv.quvi.service.sl.branch.SlReviewService;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.SlReviewVerdict;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.UserRole;
import com.daquv.quvi.entity.UserRoleSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.PrSelectedEntryRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.EnumSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 남의 PR 을 merge 하지 않고 끝내는 것은 Semantic Layer Maintainer 의 닫기 하나다. 제안자도
 * Approver 도 닫지 못하고, 닫기에는 이유가 있어야 한다. 닫힌 PR 은 merge 되지 않고 선택 집합과 닫은 사람·이유가 남아
 * 제안자가 자기 PR 목록에서 읽는다. 제안자가 다시 열어 올린 PR 도 닫은 사람이 새 판정을 남길 때까지 merge 되지 않는다 —
 * 닫은 사람이 그 PR 에 판정을 남길 수 없게 되면 그 닫기는 더 막지 않고, 제안자의 PR 목록도 그 까닭을 읽는다.
 * PR 이 열린 branch 는 누구도 지우지 못한다 — 지우면 그 기록이 함께 사라진다. 닫기와 merge 가 겹쳐도 한 쪽만 선다:
 * 판정한 뒤 그사이 PR 이 열린 상태를 떠났으면 늦은 쪽이 거절되어, 닫힌 PR 이 merge 되거나 merge 된 branch 가 닫힌 것으로
 * 덮여 다시 열리는 일이 없다.
 *
 * Rule: SV-C21, SV-I13, SV-I21, SV-I23, SV-I24, SV-I26
 */
class SlPrDeclineTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String PROPOSER = "tester";

    @Autowired private SlVersionService versionService;
    @Autowired private SlReviewService reviewService;
    @Autowired private SlBranchService branchService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private PrSelectedEntryRepository prSelectedEntryRepository;
    @Autowired private EntityManager em;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private LayerVersion openPrAddingTable(String tableName) {
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        LayerVersion branch = versionService.createBranchForUniverse(
                universeIdFor(DB_CONN_ID), "feat-" + tableName, "msg", PROPOSER);
        tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name(tableName)
                .tableName(tableName)
                .build());
        versionService.openPullRequest(branch.getVersionId(), "PR", "desc", List.of("table:" + tableName));
        return branch;
    }

    private void actAs(String userId, QuviRole... roles) {
        User user = userRepository.findLive(userId).orElseGet(() -> userRepository.save(
                User.builder().userId(userId).userPwd("").userNm(userId).build()));
        // 검토 표면은 그 PR 의 Universe 에 선 사람만 받는다 — 판정을 세는 쪽도 그 자리를 본다.
        user.assignUniverse(universeIdFor(DB_CONN_ID));
        userRoleRepository.deleteAllInBatch(userRoleRepository.findByUserId(userId));
        for (QuviRole role : roles) {
            userRoleRepository.save(UserRole.builder().userId(userId).role(role)
                    .source(UserRoleSource.DIRECT).grantedBy("test").build());
        }
        userRoleRepository.flush();
        QuviUserDetails details = new QuviUserDetails(user, EnumSet.copyOf(List.of(roles)));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    @Test
    void onlyAMaintainerWhoIsNotTheProposerClosesAPrAndOnlyWithAReason() {
        LayerVersion branch = openPrAddingTable("t_decline_who");
        Long id = branch.getVersionId();

        actAs("approver1", QuviRole.SL_APPROVER);
        assertThat(reviewService.status(id).canDecline()).isFalse();
        assertThatThrownBy(() -> versionService.declinePullRequest(id, "no"))
                .isInstanceOf(BusinessException.class);

        actAs(PROPOSER, QuviRole.SL_EDITOR, QuviRole.SL_MAINTAINER);
        assertThatThrownBy(() -> versionService.declinePullRequest(id, "no"))
                .isInstanceOf(BusinessException.class);

        actAs("maintainer1", QuviRole.SL_MAINTAINER);
        assertThat(reviewService.status(id).canDecline()).isTrue();
        assertThatThrownBy(() -> versionService.declinePullRequest(id, "  "))
                .isInstanceOf(BusinessException.class);
        // 검토 표면으로 닫기 판정을 남기면 branch 는 열린 채 DECLINED 줄만 선다
        assertThatThrownBy(() -> reviewService.review(id, SlReviewVerdict.DECLINED, "no"))
                .isInstanceOf(BusinessException.class);
        assertThat(versionRepository.findById(id).orElseThrow().getStatus()).isEqualTo(LayerVersionStatus.PR_OPEN);
    }

    @Test
    void aClosedPrKeepsItsRecordNeverMergesAndTheProposerReadsWhy() {
        LayerVersion branch = openPrAddingTable("t_decline_rec");
        Long id = branch.getVersionId();

        actAs("maintainer1", QuviRole.SL_MAINTAINER);
        versionService.declinePullRequest(id, "duplicates the existing sales model");

        LayerVersion closed = versionRepository.findById(id).orElseThrow();
        assertThat(closed.getStatus()).isEqualTo(LayerVersionStatus.CLOSED);
        assertThat(closed.getPrTitle()).isEqualTo("PR");
        assertThat(prSelectedEntryRepository.findByVersionId(id)).isNotEmpty();
        assertThatThrownBy(() -> versionService.mergePullRequest("maintainer1", id))
                .isInstanceOf(BusinessException.class);

        actAs(PROPOSER, QuviRole.SL_EDITOR);
        List<SlReviewService.MyPullRequest> mine = reviewService.myPullRequests(universeIdFor(DB_CONN_ID));
        assertThat(mine).extracting(SlReviewService.MyPullRequest::versionId).contains(id);
        SlReviewService.MyPullRequest declined = mine.stream().filter(p -> p.versionId().equals(id)).findFirst().orElseThrow();
        assertThat(declined.declined().reviewerId()).isEqualTo("maintainer1");
        assertThat(declined.declined().comment()).isEqualTo("duplicates the existing sales model");

        actAs("someone-else", QuviRole.SL_EDITOR);
        assertThat(reviewService.myPullRequests(universeIdFor(DB_CONN_ID)))
                .extracting(SlReviewService.MyPullRequest::versionId).doesNotContain(id);
    }

    @Test
    void aReDeclinedPrTellsTheProposerTheDeclineThatClosedIt() throws Exception {
        LayerVersion branch = openPrAddingTable("t_decline_twice");
        Long id = branch.getVersionId();
        actAs("maintainer1", QuviRole.SL_MAINTAINER);
        versionService.declinePullRequest(id, "rename the model first");
        actAs(PROPOSER, QuviRole.SL_EDITOR);
        branchService.reopenBranch(id);
        versionService.openPullRequest(id, "PR again", "desc", List.of("table:t_decline_twice"));
        Thread.sleep(5);
        actAs("maintainer2", QuviRole.SL_MAINTAINER);
        versionService.declinePullRequest(id, "still overlaps the sales model");

        actAs(PROPOSER, QuviRole.SL_EDITOR);
        assertThat(reviewService.myPullRequests(universeIdFor(DB_CONN_ID)))
                .filteredOn(p -> p.versionId().equals(id)).singleElement()
                .satisfies(p -> {
                    assertThat(p.declined().reviewerId()).isEqualTo("maintainer2");
                    assertThat(p.declined().comment()).isEqualTo("still overlaps the sales model");
                });
    }

    @Test
    void aDeclineStandsOverTheReopenedPrUntilTheDeclinerJudgesAgain() {
        LayerVersion branch = openPrAddingTable("t_decline_reopen");
        Long id = branch.getVersionId();
        actAs("maintainer1", QuviRole.SL_MAINTAINER);
        versionService.declinePullRequest(id, "rename the model first");

        // 닫은 PR 은 그 제안자만 다시 연다 — 다시 열면 취소한 것처럼 편집할 수 있는 branch 로 돌아온다
        actAs("someone-else", QuviRole.SL_EDITOR, QuviRole.SL_MAINTAINER);
        assertThatThrownBy(() -> branchService.reopenBranch(id)).isInstanceOf(BusinessException.class);
        actAs(PROPOSER, QuviRole.SL_EDITOR);
        LayerVersion reopened = branchService.reopenBranch(id);
        assertThat(reopened.getStatus()).isEqualTo(LayerVersionStatus.ACTIVE);
        assertThat(reopened.getPrTitle()).isNull();
        assertThat(reopened.getPrOpenedBy()).isNull();
        assertThat(prSelectedEntryRepository.findByVersionId(id)).isEmpty();
        versionService.openPullRequest(id, "PR again", "desc", List.of("table:t_decline_reopen"));
        assertThat(reviewService.myPullRequests(universeIdFor(DB_CONN_ID)))
                .filteredOn(p -> p.versionId().equals(id))
                .singleElement().satisfies(p -> assertThat(p.declined()).isNull());

        actAs("approver1", QuviRole.SL_APPROVER);
        reviewService.review(id, SlReviewVerdict.APPROVED, null);
        assertThat(reviewService.status(id).canMerge()).isFalse();
        assertThatThrownBy(() -> versionService.mergePullRequest("approver1", id))
                .isInstanceOf(BusinessException.class);

        actAs("maintainer1", QuviRole.SL_MAINTAINER);
        reviewService.review(id, SlReviewVerdict.APPROVED, null);
        assertThat(reviewService.status(id).blockers()).isEmpty();
    }

    @Test
    void aDeclineWhoseAuthorCanNoLongerJudgeStopsBlockingTheReopenedPr() {
        LayerVersion branch = openPrAddingTable("t_decline_lapsed");
        Long id = branch.getVersionId();
        actAs("maintainer1", QuviRole.SL_MAINTAINER);
        versionService.declinePullRequest(id, "rename the model first");
        actAs(PROPOSER, QuviRole.SL_EDITOR);
        branchService.reopenBranch(id);
        versionService.openPullRequest(id, "PR again", "desc", List.of("table:t_decline_lapsed"));

        actAs("maintainer1", QuviRole.SL_EDITOR);
        actAs("approver1", QuviRole.SL_APPROVER);
        reviewService.review(id, SlReviewVerdict.APPROVED, null);
        SlReviewService.ReviewStatus status = reviewService.status(id);
        assertThat(status.blockers()).isEmpty();
        assertThat(status.reviews()).filteredOn(r -> r.reviewerId().equals("maintainer1")).singleElement()
                .satisfies(r -> assertThat(r.lapsed()).isNotNull());

        // 제안자의 PR 목록도 같은 까닭을 읽는다 — 남은 반대로 보이면 손댈 것이 없는 PR 이 손댈 PR 로 뜬다
        actAs(PROPOSER, QuviRole.SL_EDITOR);
        String lapsed = status.reviews().stream().filter(r -> r.reviewerId().equals("maintainer1"))
                .findFirst().orElseThrow().lapsed();
        assertThat(reviewService.myPullRequests(universeIdFor(DB_CONN_ID)))
                .filteredOn(p -> p.versionId().equals(id)).singleElement()
                .satisfies(p -> assertThat(p.reviews()).filteredOn(r -> r.reviewerId().equals("maintainer1"))
                        .singleElement().satisfies(r -> assertThat(r.lapsed()).isEqualTo(lapsed)));
    }

    @Test
    void aBranchWithAnOpenPrCannotBeDeleted() {
        LayerVersion branch = openPrAddingTable("t_decline_del");
        Long id = branch.getVersionId();

        actAs("maintainer1", QuviRole.SL_EDITOR, QuviRole.SL_MAINTAINER);
        assertThatThrownBy(() -> versionService.deleteVersion(id))
                .isInstanceOf(BusinessException.class);

        versionService.declinePullRequest(id, "not needed");
        versionService.deleteVersion(id);
        assertThat(versionRepository.findById(id)).isEmpty();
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
    void aDeclineDoesNotOverwriteAPrThatWasMergedInTheMeantime() {
        LayerVersion branch = openPrAddingTable("t_decline_race_merged");
        Long id = branch.getVersionId();
        leaveOpenStateBehindTheServicesBack(id, LayerVersionStatus.MERGED);

        actAs("maintainer1", QuviRole.SL_MAINTAINER);
        assertThatThrownBy(() -> versionService.declinePullRequest(id, "not needed"))
                .isInstanceOf(BusinessException.class);

        em.clear();
        assertThat(versionRepository.findById(id).orElseThrow().getStatus()).isEqualTo(LayerVersionStatus.MERGED);
    }

    @Test
    void aMergeDoesNotTakeInAPrDeclinedInTheMeantime() {
        LayerVersion branch = openPrAddingTable("t_decline_race_declined");
        Long id = branch.getVersionId();
        actAs("approver1", QuviRole.SL_APPROVER);
        reviewService.review(id, SlReviewVerdict.APPROVED, null);
        assertThat(reviewService.status(id).canMerge()).isTrue();
        int mainCommits = versionRepository.findByUniverseIdAndBranchNameOrderByVersionDesc(
                universeIdFor(DB_CONN_ID), LayerVersion.MAIN_BRANCH_NAME).size();
        leaveOpenStateBehindTheServicesBack(id, LayerVersionStatus.CLOSED);

        assertThatThrownBy(() -> versionService.mergePullRequest("approver1", id))
                .isInstanceOf(BusinessException.class);

        em.clear();
        assertThat(versionRepository.findById(id).orElseThrow().getStatus()).isEqualTo(LayerVersionStatus.CLOSED);
        assertThat(versionRepository.findByUniverseIdAndBranchNameOrderByVersionDesc(
                universeIdFor(DB_CONN_ID), LayerVersion.MAIN_BRANCH_NAME)).hasSize(mainCommits);
    }
}
