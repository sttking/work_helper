package com.daquv.quvi.chat.service;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.chat.dto.ChatVocCreateRequest;
import com.daquv.quvi.chat.dto.ChatVocDto;
import com.daquv.quvi.chat.repository.ChatVocRepository;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.dto.issue.IssueEventDto;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.issue.IssueService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 신고 Issue 를 닫는 일과 같은 순간에 온 신고자의 답글은 답 없이 닫힌 채 남지 않는다: 닫기가 먼저 커밋하면
 * 답글은 그 닫힘을 보고 다시 연다. 그냥 닫기도, 답하면서 닫기도 그렇다.
 *
 * <p>테스트-관리 트랜잭션을 끈다({@code NOT_SUPPORTED}) — 두 트랜잭션이 각자 커밋해야 끼어들기가 재현된다.
 *
 * Rule: VOC-C3, VOC-I11
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class AVocCloseRacingAReplyLeavesNoReplyUnansweredTest extends BaseIntegrationTest {

    // 롤백을 끈 DB 는 다른 클래스와 함께 쓴다 — 이 Universe 의 신고만 만들고 지운다.
    private static final Long UNIVERSE = 930_101L;
    private static final String REPORTER = "voc-race-reporter";

    @Autowired private ChatVocService chatVocService;
    @Autowired private ChatVocRepository chatVocRepository;
    @Autowired private IssueService issueService;
    @Autowired private UserRepository userRepository;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    private final IssueService.Actor operator = new IssueService.Actor("voc-race-operator", UNIVERSE, false);

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        chatVocRepository.deleteAll(chatVocRepository.findAll().stream()
                .filter(v -> UNIVERSE.equals(v.getUniverseId())).toList());
        issueService.deleteUniverse(UNIVERSE);
        userRepository.findLive(REPORTER).ifPresent(userRepository::delete);
    }

    @Test
    void aReplyDuringAPlainCloseReopensTheVocIssue() throws Exception {
        ChatVocDto voc = register();
        issueService.answerVoc(operator, voc.issueId(), "어느 기간을 보셨나요?", null);

        race(voc, () -> issueService.close(operator, voc.issueId(), "COMPLETED", null));

        assertReplyWaitsForAnAnswer(voc);
    }

    @Test
    void aReplyDuringAnAnswerWithCloseReopensTheVocIssue() throws Exception {
        ChatVocDto voc = register();

        race(voc, () -> issueService.answerVoc(operator, voc.issueId(), "필터가 빠져 있었습니다", "COMPLETED"));

        assertReplyWaitsForAnAnswer(voc);
    }

    private void race(ChatVocDto voc, Runnable close) throws InterruptedException {
        CountDownLatch closed = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();

        Thread closer = new Thread(() -> {
            try {
                new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
                    close.run();
                    closed.countDown();
                    // 답글이 이 닫기의 커밋 전에 들어오도록 붙잡아 둔다 — 시험 DB 의 잠금 대기 한도(LOCK_TIMEOUT)보다 짧게.
                    sleep(500);
                });
            } catch (Throwable t) {
                failure.compareAndSet(null, t);
            }
        });
        Thread replier = new Thread(() -> {
            UserFixtures.setAuthentication(UserFixtures.createUser(REPORTER));
            try {
                assertThat(closed.await(5, TimeUnit.SECONDS)).isTrue();
                chatVocService.reply(voc.id(), "여전히 다릅니다");
            } catch (Throwable t) {
                failure.compareAndSet(null, t);
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
        closer.start();
        replier.start();
        closer.join(10_000);
        replier.join(10_000);
        assertThat(failure.get()).isNull();
    }

    private void assertReplyWaitsForAnAnswer(ChatVocDto voc) {
        IssueDto issue = issueService.get(UNIVERSE, voc.issueId());
        assertThat(issue.state())
                .as("닫기의 커밋 전에 든 답글은 닫힌 신고 Issue 에 답 없이 남는다")
                .isEqualTo("OPEN");
        assertThat(issue.vocTurn()).isEqualTo(IssueService.VOC_TURN_OPERATOR);
        assertThat(issue.events()).extracting(IssueEventDto::type)
                .containsSubsequence("CLOSED", "VOC_REPLIED", "REOPENED");
    }

    private ChatVocDto register() {
        User reporter = new User(REPORTER, "pw", REPORTER, false);
        reporter.assignUniverse(UNIVERSE);
        userRepository.save(reporter);
        LocalDateTime at = LocalDateTime.of(2026, 11, 10, 9, 0);
        workflowRepository.save(Workflow.builder().workflowId("wf-voc-race").sessionId("sess-voc-race")
                .workflowType(WorkflowType.NL2SQL).userId(REPORTER).universeId(UNIVERSE)
                .workflowStart(at).workflowEnd(at.plusMinutes(1)).workflowStatus(WorkflowStatus.completed).build());
        UserFixtures.setAuthentication(UserFixtures.createUser(REPORTER));
        return chatVocService.create(new ChatVocCreateRequest(REPORTER, UNIVERSE, "wf-voc-race", "sess-voc-race",
                "Q: 매출\nA: 100", "[틀린 숫자] 합계"));
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
