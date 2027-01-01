package com.daquv.quvi.service.issue;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.agent.UserQuestion;
import com.daquv.quvi.dto.issue.IssueCreateRequest;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssueQuestion;
import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — Issue 제목 컬럼은 Oracle 에서 300바이트다. 질문 카드처럼 사용자의 글에서 가져온 제목은 바이트로 잘려 카드가
 * 저장에서 사라지지 않고, 사람이 쓴 제목은 바이트로 넘으면 안내와 함께 거절된다.
 */
class IssueTitleByteLimitTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 930_101L;

    @Autowired private IssueService issueService;

    private final IssueService.Actor bot = new IssueService.Actor("operator", UNIVERSE, true);

    @Test
    void 질문_카드의_한글_제목은_300바이트_안으로_잘린다() {
        String question = "해지 계좌는 어느 column 으로 고르나요?".repeat(10) + "가".repeat(120);

        IssueDto card = issueService.openQuestion(bot, new IssueQuestion("QUVI_BOT", "wf-1", "ACCOUNT.STATUS_CD",
                "의미 상충", question, List.of(new UserQuestion.Option("STATUS_CD", "매일 갱신"), new UserQuestion.Option("CLOSE_YN", "월말")),
                false, null, null), null);

        assertThat(card.title().getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(300);
        assertThat(question).startsWith(card.title());
    }

    @Test
    void 사람이_쓴_한글_101자_제목은_거절된다() {
        assertThatThrownBy(() -> issueService.create(bot, new IssueCreateRequest("가".repeat(101), null, "GOLD_SQL",
                null, null, null, false, "draft-" + UUID.randomUUID())))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("UTF-8 300바이트");
        assertThat(issueService.create(bot, new IssueCreateRequest("가".repeat(100), null, "GOLD_SQL",
                null, null, null, false, "draft-" + UUID.randomUUID())).title()).hasSize(100);
    }
}
