package com.daquv.quvi.fixture;

import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.entity.SlReviewVerdict;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.sl.branch.SlReviewService;

/** PR merge 를 거치는 테스트가 쓰는 승인 — main 은 승인된 PR 로만 바뀐다. */
public final class SlReviewFixtures {

    public static final String APPROVER_ID = "sl-approver";

    private SlReviewFixtures() {
    }

    /**
     * 제안자가 아닌 Semantic Layer Approver 로 서서 그 PR 을 승인한다. 그 사람으로 선 채로 돌아온다 — 다음
     * merge 가 그 사람의 것이다. 테스트 끝에 {@code SecurityContextHolder.clearContext()} 가 필요하다.
     *
     * @param universeId 그 PR 의 Universe — 다른 Universe 에 선 사람의 승인은 세지 않는다
     */
    public static void approveAsApprover(UserRepository users, UserRoleRepository roles, SlReviewService reviews,
                                         Long universeId, Long branchVersionId) {
        User approver = users.findLive(APPROVER_ID).orElseGet(() -> {
            User created = users.save(User.builder().userId(APPROVER_ID).userPwd("").userNm("Approver").build());
            // merge 판정이 저장소에서 Approver·Maintainer 수를 센다.
            UserFixtures.grant(roles, APPROVER_ID, UserFixtures.OPERATOR_ROLES);
            return created;
        });
        approver.assignUniverse(universeId);
        users.saveAndFlush(approver);
        UserFixtures.setAuthentication(approver, UserFixtures.OPERATOR_ROLES);
        reviews.review(branchVersionId, SlReviewVerdict.APPROVED, null);
    }
}
