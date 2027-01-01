package com.daquv.quvi.service.sl;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.SlPrReview;
import com.daquv.quvi.entity.SlReviewVerdict;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.UserRole;
import com.daquv.quvi.entity.UserRoleSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.SlPrReviewRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.service.sl.branch.SlReviewService;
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
 * Purpose: boundary — PR 판정의 의견 컬럼은 Oracle 에서 1000바이트다. 승인·변경 요청의 의견과 닫는 이유가 UTF-8 1000바이트를
 * 넘으면 한도를 말하며 거절되고 아무 줄도 남지 않는다 — 한글 334자가 검사를 지나 저장에서 서버 오류로 떨어지지 않는다.
 */
class SlReviewCommentByteLimitTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;
    private static final String PROPOSER = "tester";
    private static final String TOO_WIDE = "가".repeat(334);
    private static final String WIDEST = "가".repeat(333);

    @Autowired private SlVersionService versionService;
    @Autowired private SlReviewService reviewService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SlPrReviewRepository reviewRepository;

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
    void 한글_334자_의견의_판정은_거절되고_333자는_남는다() {
        Long id = openPrAddingTable("t_comment_bytes").getVersionId();
        actAs("approver1", QuviRole.SL_APPROVER);

        assertThatThrownBy(() -> reviewService.review(id, SlReviewVerdict.CHANGES_REQUESTED, TOO_WIDE))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("UTF-8 1000바이트");
        assertThat(reviewRepository.findByVersionIdOrderBySlPrReviewIdAsc(id)).isEmpty();

        reviewService.review(id, SlReviewVerdict.CHANGES_REQUESTED, WIDEST);
        assertThat(reviewRepository.findByVersionIdOrderBySlPrReviewIdAsc(id))
                .extracting(SlPrReview::getComment).containsExactly(WIDEST);
    }

    @Test
    void 한글_334자_이유로는_PR_을_닫지_못한다() {
        Long id = openPrAddingTable("t_decline_bytes").getVersionId();
        actAs("maintainer1", QuviRole.SL_MAINTAINER);

        assertThatThrownBy(() -> versionService.declinePullRequest(id, TOO_WIDE))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("UTF-8 1000바이트");
        assertThat(reviewRepository.findByVersionIdOrderBySlPrReviewIdAsc(id)).isEmpty();
        assertThat(versionRepository.findById(id).orElseThrow().getStatus()).isEqualTo(LayerVersionStatus.PR_OPEN);
    }
}
