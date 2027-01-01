package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.branch.SlReviewService;
import com.daquv.quvi.dto.sl.ReviewView;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.sl.MainCommitView;
import com.daquv.quvi.dto.sl.RebaseResult;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.SlTableOwner;
import com.daquv.quvi.entity.SlOwnerKind;
import com.daquv.quvi.entity.SlReviewVerdict;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.UserRole;
import com.daquv.quvi.entity.UserRoleSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.SlTableOwnerRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.SlPrReviewRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — main 은 PR 로만 바뀐다. 남의 PR 은 Semantic Layer Approver·Maintainer 한 명의 승인이 있고,
 * 남아 있는 변경 요청이 없고, 바뀌는 Model 에 오너가 있으면 그 오너가 승인해야 merge 가 선다. 제안자는 자기 PR 을
 * 승인하지 못하고, 자기 PR 을 merge 하는 것은 Maintainer 만 한다 — 그때도 오너 요건과 변경 요청은 그대로 받는다.
 * 제안자에는 branch 를 만든 사람·PR 을 연 사람과 함께 그 branch 에 쓴 사람(rebase 한 사람 포함)이 든다. PR 을 취소하는 것은 제안자만 하고,
 * 취소했다 다시 열면 승인은 다시 받아야 하지만 변경 요청은 요청한 사람이 새 판정을 남길 때까지 남는다. 판정을 남긴
 * 사람이 그 PR 에 새 판정을 남길 수 없게 되면(계정이 지워졌거나, 다른 Universe 에 섰거나, 판정할 역할도 오너 자리도
 * 없거나, 오너이지만 PR 을 판정할 역할을 모두 잃었으면) 그 변경 요청은 더 merge 를 막지 않고 그 승인은 승인자 요건도
 * 오너 요건도 채우지 않으며, 판정 목록이 그 까닭을 말한다.
 *
 * Rule: SV-A10, SV-C14, SV-I13, SV-I21, SV-I22, UNI-I16
 */
class SlReviewGateTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    private static final String PROPOSER = "tester";

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private SlReviewService reviewService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SlTableOwnerRepository ownerRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private SlPrReviewRepository reviewRepository;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private VersionSettingService versionSettingService;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private LayerVersion branchAddingTable(String tableName) {
        versionService.createVersionForUniverse(universeIdFor(DB_CONN_ID), "initial main");
        LayerVersion branch = versionService.createBranchForUniverse(
                universeIdFor(DB_CONN_ID), "feat-" + tableName, "msg", PROPOSER);
        tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name(tableName)
                .tableName(tableName)
                .build());
        return branch;
    }

    private LayerVersion openPrAddingTable(String tableName) {
        LayerVersion branch = branchAddingTable(tableName);
        versionService.openPullRequest(branch.getVersionId(), "PR", "desc", List.of(tableKey(DB_CONN_ID, tableName)));
        return branch;
    }

    /** 사람을 이 test 가 말하는 역할 집합으로 세운다. */
    private void actAs(String userId, QuviRole... roles) {
        User user = userRepository.findLive(userId).orElseGet(() -> userRepository.save(
                User.builder().userId(userId).userPwd("").userNm(userId).build()));
        // 검토 표면은 그 PR 의 Universe 에 선 사람만 받는다 — 판정을 세는 쪽도 그 자리를 본다.
        user.assignUniverse(universeIdFor(DB_CONN_ID));
        // 판정을 세는 쪽은 저장된 역할을 읽는다 — 인증 주체와 행을 같은 집합으로 둔다.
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

    private void approveAs(String userId, Long branchVersionId) {
        actAs(userId, QuviRole.SL_APPROVER);
        reviewService.review(branchVersionId, SlReviewVerdict.APPROVED, null);
    }

    @Test
    void theProposerCannotApproveTheirOwnPrAndAnApproverCannotMergeIt() {
        LayerVersion branch = openPrAddingTable("t_self");

        actAs(PROPOSER, QuviRole.SL_EDITOR, QuviRole.SL_APPROVER);
        assertThatThrownBy(() -> reviewService.review(branch.getVersionId(), SlReviewVerdict.APPROVED, null))
                .isInstanceOf(BusinessException.class);

        approveAs("approver1", branch.getVersionId());
        actAs(PROPOSER, QuviRole.SL_EDITOR, QuviRole.SL_APPROVER);
        assertThatThrownBy(() -> versionService.mergePullRequest(PROPOSER, branch.getVersionId()))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void aMaintainerMergesTheirOwnPrWithoutAnyApproval() {
        LayerVersion branch = openPrAddingTable("t_maint");

        actAs(PROPOSER, QuviRole.SL_EDITOR, QuviRole.SL_MAINTAINER);
        SlReviewService.ReviewStatus status = reviewService.status(branch.getVersionId());
        assertThat(status.requiredApprovals()).isZero();
        assertThat(status.canMerge()).isTrue();
        assertThatCode(() -> versionService.mergePullRequest(PROPOSER, branch.getVersionId()))
                .doesNotThrowAnyException();
    }

    /** branch 에서 바로 들이는 한 걸음도 PR 이다 — 이력에 제안자와 merge 한 사람이 남고 제목은 branch 이름이다. */
    @Test
    void aMaintainerMergesTheirOwnBranchInOneStepAndItStaysAsAPr() {
        LayerVersion branch = branchAddingTable("t_direct");

        actAs(PROPOSER, QuviRole.SL_EDITOR, QuviRole.SL_MAINTAINER);
        assertThat(reviewService.status(branch.getVersionId()).canMerge()).isTrue();
        versionService.mergeDirectly(PROPOSER, branch.getVersionId(), null);

        MainCommitView head = reviewService.listMainHistoryWithProvenance(universeIdFor(DB_CONN_ID)).get(0);
        assertThat(head.provenance()).isNotNull();
        assertThat(head.provenance().prTitle()).isEqualTo("feat-t_direct");
        assertThat(head.provenance().proposers()).containsExactly(PROPOSER);
        assertThat(head.provenance().mergedBy()).isEqualTo(PROPOSER);
    }

    @Test
    void anyoneButAMaintainerIsToldToOpenAPrAndNoPrOpens() {
        LayerVersion branch = branchAddingTable("t_direct_no");

        actAs(PROPOSER, QuviRole.SL_EDITOR, QuviRole.SL_APPROVER);
        assertThat(reviewService.status(branch.getVersionId()).canMerge()).isFalse();
        assertThatThrownBy(() -> versionService.mergeDirectly(PROPOSER, branch.getVersionId(), null))
                .isInstanceOf(BusinessException.class);
        assertThat(versionRepository.findById(branch.getVersionId()).orElseThrow().getStatus()).isEqualTo(LayerVersionStatus.ACTIVE);
    }

    @Test
    void anOwnedTableStopsTheOneStepMergeBeforeAnyPrOpens() {
        LayerVersion branch = branchAddingTable("t_direct_owned");
        ownerRepository.save(SlTableOwner.builder()
                .universeId(universeIdFor(DB_CONN_ID))
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .tableName("t_direct_owned")
                .userId("owner1")
                .kind(SlOwnerKind.BUSINESS)
                .createdBy("test")
                .build());

        actAs(PROPOSER, QuviRole.SL_EDITOR, QuviRole.SL_MAINTAINER);
        assertThat(reviewService.status(branch.getVersionId()).canMerge()).isFalse();
        assertThatThrownBy(() -> versionService.mergeDirectly(PROPOSER, branch.getVersionId(), null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("t_direct_owned");
        assertThat(versionRepository.findById(branch.getVersionId()).orElseThrow().getStatus()).isEqualTo(LayerVersionStatus.ACTIVE);
    }

    /** main 이 fork 뒤에 들인 Semantic Table 은 이 merge 가 건드리지 않는다 — 그 오너는 요건이 아니다. */
    @Test
    void anOwnedTableMainTookInAfterTheForkIsNoOwnerRequirementOfTheBranch() {
        LayerVersion branch = branchAddingTable("t_after_fork_mine");
        LayerVersion other = versionService.createBranchForUniverse(
                universeIdFor(DB_CONN_ID), "feat-main-owned", "msg", PROPOSER);
        tableRepository.save(SemanticTable.builder()
                .versionId(other.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("t_after_fork_owned")
                .tableName("t_after_fork_owned")
                .build());
        mergeService.merge(PROPOSER, other.getVersionId());
        ownerRepository.save(SlTableOwner.builder()
                .universeId(universeIdFor(DB_CONN_ID))
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .tableName("t_after_fork_owned")
                .userId("owner1")
                .kind(SlOwnerKind.BUSINESS)
                .createdBy("test")
                .build());

        actAs(PROPOSER, QuviRole.SL_EDITOR, QuviRole.SL_MAINTAINER);
        SlReviewService.ReviewStatus status = reviewService.status(branch.getVersionId());
        assertThat(status.ownerRequirements()).isEmpty();
        assertThat(status.canMerge()).isTrue();
        assertThatCode(() -> versionService.mergeDirectly(PROPOSER, branch.getVersionId(), null))
                .doesNotThrowAnyException();
    }

    @Test
    void oneApprovalFromAnyoneElseIsEnoughAndAMaintainerCountsAsAnApprover() {
        LayerVersion branch = openPrAddingTable("t_one");

        actAs("maint1", QuviRole.SL_MAINTAINER);
        assertThat(reviewService.status(branch.getVersionId()).requiredApprovals()).isEqualTo(1);
        reviewService.review(branch.getVersionId(), SlReviewVerdict.APPROVED, null);
        assertThatCode(() -> versionService.mergePullRequest("maint1", branch.getVersionId()))
                .doesNotThrowAnyException();
    }

    @Test
    void anOutstandingChangeRequestBlocksTheMergeEvenForAMaintainersOwnPr() {
        LayerVersion branch = openPrAddingTable("t_changes");

        actAs("approver2", QuviRole.SL_APPROVER);
        reviewService.review(branch.getVersionId(), SlReviewVerdict.CHANGES_REQUESTED, "이름을 고쳐 주세요");
        approveAs("approver1", branch.getVersionId());

        assertThatThrownBy(() -> versionService.mergePullRequest("approver1", branch.getVersionId()))
                .isInstanceOf(BusinessException.class);

        actAs(PROPOSER, QuviRole.SL_EDITOR, QuviRole.SL_MAINTAINER);
        assertThatThrownBy(() -> versionService.mergePullRequest(PROPOSER, branch.getVersionId()))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void anOwnedTableNeedsItsOwnersApprovalEvenForAMaintainersOwnPr() {
        LayerVersion branch = openPrAddingTable("t_owned_m");
        actAs("owner1", QuviRole.SL_APPROVER);
        ownerRepository.save(SlTableOwner.builder()
                .universeId(universeIdFor(DB_CONN_ID))
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .tableName("t_owned_m")
                .userId("owner1")
                .kind(SlOwnerKind.BUSINESS)
                .createdBy("test")
                .build());

        actAs(PROPOSER, QuviRole.SL_EDITOR, QuviRole.SL_MAINTAINER);
        assertThatThrownBy(() -> versionService.mergePullRequest(PROPOSER, branch.getVersionId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("t_owned_m");

        approveAs("owner1", branch.getVersionId());
        actAs(PROPOSER, QuviRole.SL_EDITOR, QuviRole.SL_MAINTAINER);
        assertThatCode(() -> versionService.mergePullRequest(PROPOSER, branch.getVersionId()))
                .doesNotThrowAnyException();
    }

    @Test
    void anOwnedTableNeedsItsOwnersApproval() {
        LayerVersion branch = openPrAddingTable("t_owned");
        actAs("owner1", QuviRole.SL_APPROVER);
        ownerRepository.save(SlTableOwner.builder()
                .universeId(universeIdFor(DB_CONN_ID))
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .tableName("t_owned")
                .userId("owner1")
                .kind(SlOwnerKind.BUSINESS)
                .createdBy("test")
                .build());

        approveAs("approver1", branch.getVersionId());
        assertThatThrownBy(() -> versionService.mergePullRequest("approver1", branch.getVersionId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("t_owned");

        approveAs("owner1", branch.getVersionId());
        actAs("approver1", QuviRole.SL_APPROVER);
        assertThatCode(() -> versionService.mergePullRequest("approver1", branch.getVersionId()))
                .doesNotThrowAnyException();
    }

    /** merge 는 PR 기록을 지우지 않는다 — main 이력이 그 commit 의 제안자·승인자·merge 한 사람을 답한다. */
    @Test
    void theMergedPrStaysBehindTheMainCommitWithItsProposerApproverAndMerger() {
        LayerVersion branch = openPrAddingTable("t_hist");
        approveAs("approver1", branch.getVersionId());
        actAs("maint1", QuviRole.SL_MAINTAINER);
        versionService.mergePullRequest("maint1", branch.getVersionId());

        assertThat(reviewRepository.findByVersionIdOrderBySlPrReviewIdAsc(branch.getVersionId())).hasSize(1);
        MainCommitView head = reviewService.listMainHistoryWithProvenance(universeIdFor(DB_CONN_ID)).get(0);
        assertThat(head.provenance()).isNotNull();
        assertThat(head.provenance().branchName()).isEqualTo("feat-t_hist");
        assertThat(head.provenance().proposers()).contains(PROPOSER);
        assertThat(head.provenance().reviews()).extracting(ReviewView::reviewerId)
                .containsExactly("approver1");
        assertThat(head.provenance().mergedBy()).isEqualTo("maint1");
    }

    @Test
    void reopeningThePrDiscardsTheEarlierApprovals() {
        LayerVersion branch = openPrAddingTable("t_reopen");
        approveAs("approver1", branch.getVersionId());

        // 사이를 두지 않는다 — API·agent 는 같은 초 안에 취소하고 다시 연다.
        actAs(PROPOSER, QuviRole.SL_EDITOR);
        versionService.cancelPullRequest(branch.getVersionId());
        versionService.openPullRequest(branch.getVersionId(), "PR again", "desc", List.of(tableKey(DB_CONN_ID, "t_reopen")));

        LocalDateTime earlierOpening = reviewRepository.findByVersionIdOrderBySlPrReviewIdAsc(branch.getVersionId())
                .get(0).getPrOpenedAt().truncatedTo(ChronoUnit.SECONDS);
        assertThat(versionRepository.findById(branch.getVersionId()).orElseThrow().getPrCreatedAt()
                .truncatedTo(ChronoUnit.SECONDS)).isAfter(earlierOpening);
        assertThat(reviewService.status(branch.getVersionId()).approvals()).isZero();
        assertThatThrownBy(() -> versionService.mergePullRequest("approver1", branch.getVersionId()))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void aChangeRequestOutlivesTheCancelAndStopsTheOneStepMerge() {
        LayerVersion branch = openPrAddingTable("t_cr_cancel");
        actAs("approver2", QuviRole.SL_APPROVER);
        reviewService.review(branch.getVersionId(), SlReviewVerdict.CHANGES_REQUESTED, "다시 봐 주세요");

        actAs(PROPOSER, QuviRole.SL_EDITOR);
        versionService.cancelPullRequest(branch.getVersionId());

        actAs("maint1", QuviRole.SL_EDITOR, QuviRole.SL_MAINTAINER);
        assertThatThrownBy(() -> versionService.mergeDirectly("maint1", branch.getVersionId(), null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("approver2");
        assertThat(versionRepository.findById(branch.getVersionId()).orElseThrow().getStatus())
                .isEqualTo(LayerVersionStatus.ACTIVE);
    }

    @Test
    void onlyAProposerCancelsThePr() {
        LayerVersion branch = openPrAddingTable("t_cancel_other");

        actAs("editor2", QuviRole.SL_EDITOR);
        assertThatThrownBy(() -> versionService.cancelPullRequest(branch.getVersionId()))
                .isInstanceOf(BusinessException.class);
        actAs("maint1", QuviRole.SL_EDITOR, QuviRole.SL_MAINTAINER);
        assertThatThrownBy(() -> versionService.cancelPullRequest(branch.getVersionId()))
                .isInstanceOf(BusinessException.class);
        assertThat(versionRepository.findById(branch.getVersionId()).orElseThrow().getStatus())
                .isEqualTo(LayerVersionStatus.PR_OPEN);

        actAs(PROPOSER, QuviRole.SL_EDITOR);
        assertThatCode(() -> versionService.cancelPullRequest(branch.getVersionId()))
                .doesNotThrowAnyException();
    }

    @Test
    void theReviewerLiftsTheirChangeRequestByApprovingTheReopenedPr() {
        LayerVersion branch = openPrAddingTable("t_cr_lift");
        actAs("approver2", QuviRole.SL_APPROVER);
        reviewService.review(branch.getVersionId(), SlReviewVerdict.CHANGES_REQUESTED, "다시 봐 주세요");

        actAs(PROPOSER, QuviRole.SL_EDITOR);
        versionService.cancelPullRequest(branch.getVersionId());
        versionService.openPullRequest(branch.getVersionId(), "PR again", "desc", List.of(tableKey(DB_CONN_ID, "t_cr_lift")));

        actAs("approver2", QuviRole.SL_APPROVER);
        assertThat(reviewService.status(branch.getVersionId()).blockers())
                .anyMatch(b -> b.contains("approver2"));
        reviewService.review(branch.getVersionId(), SlReviewVerdict.APPROVED, null);
        assertThat(reviewService.status(branch.getVersionId()).blockers()).isEmpty();
        assertThatCode(() -> versionService.mergePullRequest("approver2", branch.getVersionId()))
                .doesNotThrowAnyException();
    }

    @Test
    void aChangeRequestWhoseAuthorsAccountWasDeletedNoLongerBlocks() {
        LayerVersion branch = openPrAddingTable("t_cr_deleted");
        actAs("approver2", QuviRole.SL_APPROVER);
        reviewService.review(branch.getVersionId(), SlReviewVerdict.CHANGES_REQUESTED, "다시 봐 주세요");
        approveAs("approver1", branch.getVersionId());

        userRepository.findLive("approver2").orElseThrow().markDeleted(LocalDateTime.now());
        userRepository.flush();

        actAs("approver1", QuviRole.SL_APPROVER);
        SlReviewService.ReviewStatus status = reviewService.status(branch.getVersionId());
        assertThat(status.blockers()).isEmpty();
        assertThat(status.reviews()).filteredOn(r -> r.reviewerId().equals("approver2")).singleElement()
                .satisfies(r -> assertThat(r.lapsed()).contains("계정"));
        assertThatCode(() -> versionService.mergePullRequest("approver1", branch.getVersionId()))
                .doesNotThrowAnyException();
    }

    @Test
    void aChangeRequestWhoseAuthorCanNoLongerReviewNoLongerBlocks() {
        LayerVersion branch = openPrAddingTable("t_cr_role_lost");
        actAs("approver2", QuviRole.SL_APPROVER);
        reviewService.review(branch.getVersionId(), SlReviewVerdict.CHANGES_REQUESTED, "다시 봐 주세요");
        approveAs("approver1", branch.getVersionId());

        // 역할을 잃어도 바뀌는 Semantic Table 의 오너면 아직 판정할 수 있다 — 그 변경 요청은 남는다.
        actAs("approver2", QuviRole.SL_EDITOR);
        ownerRepository.save(SlTableOwner.builder()
                .universeId(universeIdFor(DB_CONN_ID))
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .tableName("t_cr_role_lost")
                .userId("approver2")
                .kind(SlOwnerKind.BUSINESS)
                .createdBy("test")
                .build());
        actAs("approver1", QuviRole.SL_APPROVER);
        assertThat(reviewService.status(branch.getVersionId()).blockers()).anyMatch(b -> b.contains("approver2"));

        ownerRepository.deleteAll(ownerRepository.findByUniverseIdOrderByTableNameAscUserIdAsc(universeIdFor(DB_CONN_ID)));
        ownerRepository.flush();
        assertThat(reviewService.status(branch.getVersionId()).blockers()).isEmpty();
        assertThatCode(() -> versionService.mergePullRequest("approver1", branch.getVersionId()))
                .doesNotThrowAnyException();
    }

    @Test
    void aChangeRequestWhoseAuthorMovedToAnotherUniverseNoLongerBlocks() {
        LayerVersion branch = openPrAddingTable("t_cr_moved");
        actAs("approver2", QuviRole.SL_APPROVER);
        reviewService.review(branch.getVersionId(), SlReviewVerdict.CHANGES_REQUESTED, "다시 봐 주세요");
        approveAs("approver1", branch.getVersionId());

        actAs("approver1", QuviRole.SL_APPROVER);
        assertThat(reviewService.status(branch.getVersionId()).blockers()).anyMatch(b -> b.contains("approver2"));
        userRepository.findLive("approver2").orElseThrow().assignUniverse(universeIdFor(2));
        userRepository.flush();

        SlReviewService.ReviewStatus status = reviewService.status(branch.getVersionId());
        assertThat(status.blockers()).isEmpty();
        assertThat(status.reviews()).filteredOn(r -> r.reviewerId().equals("approver2")).singleElement()
                .satisfies(r -> assertThat(r.lapsed()).contains("Universe"));
    }

    @Test
    void anApprovalWhoseAuthorMovedToAnotherUniverseNoLongerCounts() {
        LayerVersion branch = openPrAddingTable("t_ap_moved");
        approveAs("approver2", branch.getVersionId());

        actAs("approver1", QuviRole.SL_APPROVER);
        assertThat(reviewService.status(branch.getVersionId()).blockers()).isEmpty();
        userRepository.findLive("approver2").orElseThrow().assignUniverse(universeIdFor(2));
        userRepository.flush();

        SlReviewService.ReviewStatus status = reviewService.status(branch.getVersionId());
        assertThat(status.approvals()).isZero();
        assertThat(status.blockers()).isNotEmpty();
        assertThat(status.reviews()).filteredOn(r -> r.reviewerId().equals("approver2")).singleElement()
                .satisfies(r -> assertThat(r.lapsed()).contains("Universe"));
        assertThatThrownBy(() -> versionService.mergePullRequest("approver1", branch.getVersionId()))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void anOwnersApprovalStopsMeetingTheOwnerRequirementOnceTheyMoveToAnotherUniverse() {
        LayerVersion branch = openPrAddingTable("t_owner_moved");
        actAs("owner1", QuviRole.SL_EDITOR);
        ownerRepository.save(SlTableOwner.builder()
                .universeId(universeIdFor(DB_CONN_ID))
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .tableName("t_owner_moved")
                .userId("owner1")
                .kind(SlOwnerKind.BUSINESS)
                .createdBy("test")
                .build());
        reviewService.review(branch.getVersionId(), SlReviewVerdict.APPROVED, null);
        approveAs("approver1", branch.getVersionId());
        assertThat(reviewService.status(branch.getVersionId()).blockers()).isEmpty();

        // 오너 행은 사람이 다른 Universe 로 옮겨도 남는다 — 그 승인이 오너 요건을 채우면 안 된다.
        userRepository.findLive("owner1").orElseThrow().assignUniverse(universeIdFor(2));
        userRepository.flush();

        SlReviewService.ReviewStatus status = reviewService.status(branch.getVersionId());
        assertThat(status.ownerRequirements()).singleElement()
                .satisfies(req -> assertThat(req.satisfied()).isFalse());
        assertThat(status.blockers()).anyMatch(b -> b.contains("t_owner_moved"));
        assertThat(status.reviews()).filteredOn(r -> r.reviewerId().equals("owner1")).singleElement()
                .satisfies(r -> assertThat(r.lapsed()).contains("Universe"));
    }

    @Test
    void anOwnersApprovalStopsMeetingTheOwnerRequirementOnceTheyLoseEveryRoleThatCanJudgeAPr() {
        LayerVersion branch = openPrAddingTable("t_owner_role_lost");
        actAs("owner1", QuviRole.SL_EDITOR);
        ownerRepository.save(SlTableOwner.builder()
                .universeId(universeIdFor(DB_CONN_ID))
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .tableName("t_owner_role_lost")
                .userId("owner1")
                .kind(SlOwnerKind.BUSINESS)
                .createdBy("test")
                .build());
        reviewService.review(branch.getVersionId(), SlReviewVerdict.APPROVED, null);
        approveAs("approver1", branch.getVersionId());
        assertThat(reviewService.status(branch.getVersionId()).blockers()).isEmpty();

        // 오너 행은 역할을 거둬도 남는다 — 판정 표면에 닿지 못하게 된 오너의 승인이 오너 요건을 채우면 안 된다.
        actAs("owner1", QuviRole.AUDITOR);
        actAs("approver1", QuviRole.SL_APPROVER);

        SlReviewService.ReviewStatus status = reviewService.status(branch.getVersionId());
        assertThat(status.ownerRequirements()).singleElement()
                .satisfies(req -> assertThat(req.satisfied()).isFalse());
        assertThat(status.blockers()).anyMatch(b -> b.contains("t_owner_role_lost"));
        assertThat(status.reviews()).filteredOn(r -> r.reviewerId().equals("owner1")).singleElement()
                .satisfies(r -> assertThat(r.lapsed()).contains("Universe Admin"));
        assertThatThrownBy(() -> versionService.mergePullRequest("approver1", branch.getVersionId()))
                .isInstanceOf(BusinessException.class);

        // Universe Admin 은 PR 을 판정할 수 있는 역할이다 — 다시 주면 그 승인이 다시 센다.
        actAs("owner1", QuviRole.UNIVERSE_ADMIN);
        actAs("approver1", QuviRole.SL_APPROVER);
        assertThat(reviewService.status(branch.getVersionId()).blockers()).isEmpty();
    }

    @Test
    void anApprovalWhoseAuthorLostTheRoleSaysWhyItNoLongerCounts() {
        LayerVersion branch = openPrAddingTable("t_ap_role_lost");
        approveAs("approver2", branch.getVersionId());

        actAs("approver2", QuviRole.SL_EDITOR);
        actAs("approver1", QuviRole.SL_APPROVER);
        SlReviewService.ReviewStatus status = reviewService.status(branch.getVersionId());
        assertThat(status.approvals()).isZero();
        assertThat(status.reviews()).filteredOn(r -> r.reviewerId().equals("approver2")).singleElement()
                .satisfies(r -> assertThat(r.lapsed()).contains("Semantic Layer Approver"));
    }

    @Test
    void someoneWhoWroteToTheBranchCannotApproveThePrSomeoneElseOpened() throws Exception {
        LayerVersion branch = branchAddingTable("t_writer");

        actAs("writer_c", QuviRole.SL_EDITOR, QuviRole.SL_APPROVER);
        versionSettingService.patch(branch.getVersionId(),
                new ObjectMapper().readTree("{\"tableTopK\": 9}"));

        actAs(PROPOSER, QuviRole.SL_EDITOR);
        versionService.openPullRequest(branch.getVersionId(), "PR", "desc", List.of(tableKey(DB_CONN_ID, "t_writer")));

        actAs("writer_c", QuviRole.SL_EDITOR, QuviRole.SL_APPROVER);
        assertThat(reviewService.status(branch.getVersionId()).proposers()).contains("writer_c");
        assertThatThrownBy(() -> reviewService.review(branch.getVersionId(), SlReviewVerdict.APPROVED, null))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void someoneWhoRebasedTheBranchCannotApproveThePrSomeoneElseOpened() {
        LayerVersion branch = branchAddingTable("t_rebased");
        LayerVersion other = versionService.createBranchForUniverse(
                universeIdFor(DB_CONN_ID), "feat-advance-main", "msg", PROPOSER);
        tableRepository.save(SemanticTable.builder()
                .versionId(other.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name("t_advance")
                .tableName("t_advance")
                .build());
        mergeService.merge(PROPOSER, other.getVersionId());

        actAs("rebaser_c", QuviRole.SL_EDITOR, QuviRole.SL_APPROVER);
        assertThat(versionService.rebaseBranch("rebaser_c", branch.getVersionId(), null).getStatus())
                .isEqualTo(RebaseResult.Status.APPLIED);

        actAs(PROPOSER, QuviRole.SL_EDITOR);
        versionService.openPullRequest(branch.getVersionId(), "PR", "desc", List.of(tableKey(DB_CONN_ID, "t_rebased")));

        actAs("rebaser_c", QuviRole.SL_EDITOR, QuviRole.SL_APPROVER);
        assertThat(reviewService.status(branch.getVersionId()).proposers()).contains("rebaser_c");
        assertThatThrownBy(() -> reviewService.review(branch.getVersionId(), SlReviewVerdict.APPROVED, null))
                .isInstanceOf(BusinessException.class);
    }
}
