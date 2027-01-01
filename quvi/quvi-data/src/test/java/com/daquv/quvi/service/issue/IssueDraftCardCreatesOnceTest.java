package com.daquv.quvi.service.issue;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.issue.IssueCreateRequest;
import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — agent 의 초안 카드 하나로는 Issue 가 한 번만 생긴다. 다시 연 대화의 카드는 누르기 전 모양으로 다시 서므로,
 * 두 번째 누름은 거절되고 Issue 는 늘지 않는다. 카드에서 만든 Issue 는 "agent 를 거쳐 열림" 으로 남는다. 카드가 없는 만들기는
 * 거절된다 — 초안 카드가 하나뿐인 출구다. 같은 카드 판정은 모든 Universe 의 Issue 를 본다 — 카드를 누른 뒤 Universe 가 바뀐
 * 사람이 다시 누르면 거절되고, 앞의 Issue 가 다른 Universe 의 것이면 거절 문구에 그 번호를 싣지 않는다.
 *
 * Rule: ISS-C2, ISS-I3, ISS-I4
 */
class IssueDraftCardCreatesOnceTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 940_001L;

    @Autowired private IssueService issueService;

    @Test
    void 같은_초안_카드로_두_번_만들지_못한다() {
        IssueService.Actor presser = new IssueService.Actor("card-presser", UNIVERSE, false);
        IssueCreateRequest card = new IssueCreateRequest("카드에서", null, "BUSINESS_REQUEST", null, null, null,
                true, "draft-uuid-1");

        Long first = issueService.create(presser, card).id();

        assertThatThrownBy(() -> issueService.create(presser, card)).isInstanceOf(BusinessException.class);
        assertThat(issueService.search(UNIVERSE, null, 0, 50).total()).isEqualTo(1);
        assertThat(issueService.get(UNIVERSE, first).events())
                .anyMatch(e -> "CREATED".equals(e.type()) && e.viaAgent() && "card-presser".equals(e.actorId()));
    }

    @Test
    void Universe_가_바뀐_뒤에도_같은_초안_카드로_두_번_만들지_못하고_앞의_번호를_흘리지_않는다() {
        IssueService.Actor before = new IssueService.Actor("card-presser", UNIVERSE + 1, false);
        IssueService.Actor after = new IssueService.Actor("card-presser", UNIVERSE, false);
        IssueCreateRequest card = new IssueCreateRequest("카드에서", null, "BUSINESS_REQUEST", null, null, null,
                true, "draft-uuid-2");
        Long first = issueService.create(before, card).id();

        assertThatThrownBy(() -> issueService.create(after, card))
                .isInstanceOf(BusinessException.class)
                .message().doesNotContain("#" + first);
        assertThat(issueService.search(UNIVERSE, null, 0, 50).total()).isZero();
    }

    @Test
    void 초안_카드가_없는_만들기는_거절된다() {
        IssueService.Actor presser = new IssueService.Actor("card-presser", UNIVERSE, false);
        IssueCreateRequest noCard = new IssueCreateRequest("카드 없이", null, "BUSINESS_REQUEST", null, null, null,
                false, null);

        assertThatThrownBy(() -> issueService.create(presser, noCard)).isInstanceOf(BusinessException.class);
        assertThat(issueService.search(UNIVERSE, null, 0, 50).total()).isZero();
    }
}
