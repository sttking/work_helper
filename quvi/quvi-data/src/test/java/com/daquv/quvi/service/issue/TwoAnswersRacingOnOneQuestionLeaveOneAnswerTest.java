package com.daquv.quvi.service.issue;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.agent.UserQuestion;
import com.daquv.quvi.dto.issue.IssueAnswerRequest;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssueEventDto;
import com.daquv.quvi.dto.issue.IssueQuestion;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.TestDatabases;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 같은 질문에 두 요청이 함께 들어와도 답은 한 번만 남는다: 먼저 잡은 쪽이 커밋하기 전까지 다른 쪽은 질문 행을
 * 기다리고, 커밋 뒤에는 이미 닫힌 질문으로 거절된다.
 *
 * <p>테스트-관리 트랜잭션을 끈다({@code NOT_SUPPORTED}) — 두 트랜잭션이 각자 커밋해야 끼어들기가 재현된다.
 *
 * Rule: ISS-I10
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class TwoAnswersRacingOnOneQuestionLeaveOneAnswerTest extends BaseIntegrationTest {

    // 롤백을 끈 DB 는 다른 클래스와 함께 쓴다 — 이 Universe 의 Issue 만 만들고 지운다.
    private static final Long UNIVERSE = 930_201L;

    @Autowired private IssueService issueService;
    @Autowired private PlatformTransactionManager transactionManager;

    private final IssueService.Actor bot = new IssueService.Actor("race-operator", UNIVERSE, true);
    private final IssueService.Actor first = new IssueService.Actor("race-first", UNIVERSE, false);
    private final IssueService.Actor second = new IssueService.Actor("race-second", UNIVERSE, false);

    @AfterEach
    void tearDown() {
        issueService.deleteUniverse(UNIVERSE);
    }

    @Test
    void theSecondAnswerWaitsForTheFirstCommitAndIsThenRefused() throws Exception {
        Long id = issueService.openQuestion(bot, new IssueQuestion("QUVI_BOT", "wf-race", "ACCOUNT.CLOSE_YN",
                "의미 상충", "해지 계좌는 어느 column 으로 고르나요?",
                List.of(new UserQuestion.Option("STATUS_CD", "매일 갱신"), new UserQuestion.Option("CLOSE_YN", "월말")),
                false, null, null), null).id();
        CountDownLatch answered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> firstAnswer = pool.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
                issueService.answer(first, id, new IssueAnswerRequest(List.of("STATUS_CD"), null, null));
                answered.countDown();
                await(release);
            }));
            assertThat(answered.await(5, TimeUnit.SECONDS)).isTrue();
            Future<IssueDto> secondAnswer = pool.submit(
                    () -> issueService.answer(second, id, new IssueAnswerRequest(List.of("CLOSE_YN"), null, null)));

            assertThatThrownBy(() -> secondAnswer.get(1, TimeUnit.SECONDS))
                    .as("먼저 든 답이 커밋되기 전에 둘째 답이 질문 행을 지나간다")
                    .isInstanceOf(TimeoutException.class);
            release.countDown();
            firstAnswer.get(5, TimeUnit.SECONDS);
            assertThatThrownBy(() -> secondAnswer.get(5, TimeUnit.SECONDS))
                    .hasRootCauseInstanceOf(BusinessException.class);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }

        IssueDto issue = issueService.get(UNIVERSE, id);
        assertThat(issue.question().answer().answeredBy()).isEqualTo("race-first");
        assertThat(issue.events()).extracting(IssueEventDto::type).filteredOn("ANSWERED"::equals).hasSize(1);
        assertThat(issue.events()).extracting(IssueEventDto::type).filteredOn("CLOSED"::equals).hasSize(1);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
