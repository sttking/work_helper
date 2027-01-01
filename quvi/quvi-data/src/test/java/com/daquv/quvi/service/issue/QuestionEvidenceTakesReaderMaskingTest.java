package com.daquv.quvi.service.issue;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.agent.UserQuestion;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssueQuestion;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.service.sql.mask.AdminScreenGroup;
import com.daquv.quvi.service.sql.mask.MaskingExceptionsForTest;
import com.daquv.quvi.service.sql.mask.MaskingView;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 질문 Issue 의 근거 표는 읽는 사람의 Masking 으로 나간다. 운영자 판정으로 가린 근거(Hide from users 값이
 * 남아 있다)는 일반 사용자에게 모든 칸이 가려져 나가고, 근거 표는 원본을 들지 않으므로 원본 예외도 역할의 기본 판정으로
 * 내려간다. 일반 사용자 판정으로 가린 근거는 누구에게나 저장된 그대로 나간다. 여는 쪽이 판정을 적어 보내도 받지 않는다.
 *
 * Rule: DM-O13
 */
@Isolated("Masking Exception 의 정적 연결을 바꾼다")
class QuestionEvidenceTakesReaderMaskingTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 930_101L;
    private static final String HIDDEN_FROM_USERS = "Acme Trading";

    @Autowired private IssueService issueService;

    private final IssueService.Actor bot = new IssueService.Actor("operator", UNIVERSE, true);

    @AfterEach
    void clearThread() {
        SecurityContextHolder.clearContext();
        MaskingViewer.set(null);
    }

    @Test
    void 운영자가_연_근거는_일반_사용자에게_가려지고_운영자에게는_그대로다() {
        as(Set.of(QuviRole.UNIVERSE_ADMIN));
        // 여는 쪽이 "일반 사용자 판정" 이라고 적어 보내도 이 run 의 판정으로 적힌다.
        Long id = open(MaskingView.CUSTOMER.name()).id();

        as(Set.of(QuviRole.SL_EDITOR));
        assertThat(rows(issueService.get(UNIVERSE, id))).containsExactly(List.of("***", "***"));
        assertThat(issueService.search(UNIVERSE, new IssueService.Search("ALL", null, null, null, null, null, null,
                "question"), 0, 200).content().stream().filter(i -> i.id().equals(id)).map(this::rows))
                .containsExactly(List.of(List.of("***", "***")));

        as(Set.of(QuviRole.AUDITOR));
        assertThat(rows(issueService.get(UNIVERSE, id))).containsExactly(List.of("***", "***"));

        as(Set.of(QuviRole.UNIVERSE_ADMIN));
        assertThat(rows(issueService.get(UNIVERSE, id))).containsExactly(List.of(HIDDEN_FROM_USERS, "12"));
    }

    @Test
    void 일반_사용자가_연_근거는_일반_사용자에게도_그대로다() {
        as(Set.of(QuviRole.SL_EDITOR));
        Long id = open(null).id();

        assertThat(rows(issueService.get(UNIVERSE, id))).containsExactly(List.of("***", "12"));
    }

    @Test
    void 원본_예외는_근거_표에서_역할의_기본_판정이고_가림_예외는_운영자도_가린다() throws Exception {
        as(Set.of(QuviRole.UNIVERSE_ADMIN));
        Long id = open(null).id();
        MaskingViewer.set(new MaskingViewer.Scope(AdminScreenGroup.CONSOLE, false));

        try (AutoCloseable ignored = MaskingExceptionsForTest.use((group, user, roles) -> MaskingView.ORIGINAL)) {
            as(Set.of(QuviRole.SL_EDITOR));
            assertThat(rows(issueService.get(UNIVERSE, id))).containsExactly(List.of("***", "***"));
        }
        try (AutoCloseable ignored = MaskingExceptionsForTest.use((group, user, roles) -> MaskingView.CUSTOMER)) {
            as(Set.of(QuviRole.UNIVERSE_ADMIN));
            assertThat(rows(issueService.get(UNIVERSE, id))).containsExactly(List.of("***", "***"));
        }
    }

    private static void as(Set<QuviRole> roles) {
        UserFixtures.setAuthentication(UserFixtures.createUser("reader"), roles);
    }

    /** 운영자 판정이면 Hide from users 값이 원본으로, 일반 사용자 판정이면 가린 채로 근거에 실린다 — ExecuteSql 이 돌려준 그대로. */
    private IssueDto open(String claimedVerdict) {
        String customer = MaskingViewer.currentIsOperator() ? HIDDEN_FROM_USERS : "***";
        return issueService.openQuestion(bot, new IssueQuestion("QUVI_BOT", "wf-1", "ORDERS.CUSTOMER_NM · ORDERS.CNT",
                "의미 상충", "거래처 이름은 어느 column 으로 읽나요?",
                List.of(new UserQuestion.Option("CUSTOMER_NM", "이름"), new UserQuestion.Option("ALIAS_NM", "별칭")),
                false, new IssueQuestion.Evidence("SELECT customer_nm, COUNT(*) FROM orders GROUP BY customer_nm",
                        List.of("customer_nm", "cnt"), List.of(List.of(customer, "12")), null, claimedVerdict), null),
                null);
    }

    private List<List<String>> rows(IssueDto issue) {
        return issue.question().evidence().rows();
    }
}
