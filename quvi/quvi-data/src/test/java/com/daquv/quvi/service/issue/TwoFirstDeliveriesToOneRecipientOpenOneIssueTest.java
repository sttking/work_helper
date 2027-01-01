package com.daquv.quvi.service.issue;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.UniverseRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 한 받는 곳과 Trigger 에 열린 QuFeed Issue 가 없을 때 첫 발송 둘이, 또는 첫 응답과 첫 발송이 함께 들어와도
 * Issue 는 하나만 열린다: 먼저 잡은 쪽이 커밋하기 전까지 다른 쪽은 기다리고, 커밋 뒤에는 먼저 연 Issue 에 댓글로 붙는다.
 *
 * <p>테스트-관리 트랜잭션을 끈다({@code NOT_SUPPORTED}) — 두 트랜잭션이 각자 커밋해야 끼어들기가 재현된다.
 *
 * Rule: ISS-I14
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class TwoFirstDeliveriesToOneRecipientOpenOneIssueTest extends BaseIntegrationTest {

    private static final String RECIPIENT = "재무팀";

    @Autowired private IssueService issueService;
    @Autowired private QuFeedThreadService quFeedThreads;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    private Long universeId;

    @BeforeEach
    void setUp() {
        // 잠글 Universe 행이 있어야 한다 — 롤백을 끈 DB 는 다른 클래스와 함께 쓰므로 이 클래스의 행만 만들고 지운다.
        universeId = universeRepository.save(Universe.builder().name("qufeed-delivery-race").build()).getUniverseId();
    }

    @AfterEach
    void tearDown() {
        issueService.deleteUniverse(universeId);
        universeRepository.deleteById(universeId);
    }

    @Test
    void theSecondFirstDeliveryWaitsForTheFirstCommitAndJoinsItsIssue() throws Exception {
        Long[] issues = race(() -> deliver("wf-a"), () -> deliver("wf-b"));

        assertThat(issues[1]).isEqualTo(issues[0]);
        assertThat(issueService.get(universeId, issues[0]).events())
                .filteredOn(e -> "COMMENTED".equals(e.type())).hasSize(2);
    }

    @Test
    void aFirstDeliveryWaitsForAFirstResponseThatOpensTheIssueAndJoinsIt() throws Exception {
        Long[] issues = race(() -> respond("wf-r"), () -> deliver("wf-d"));

        assertThat(issues[1]).isEqualTo(issues[0]);
        assertThat(issueService.get(universeId, issues[0]).events())
                .filteredOn(e -> "COMMENTED".equals(e.type())).hasSize(2);
    }

    // first 가 제 트랜잭션 안에서 Issue 를 연 뒤 커밋을 미루는 동안 second 가 지나가지 못함을 보고, 둘이 돌려준 Issue id 를 낸다.
    private Long[] race(Callable<Long> first, Callable<Long> second) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Long> firstRun = pool.submit(() -> new TransactionTemplate(transactionManager).execute(s -> {
                Long id = call(first);
                done.countDown();
                await(release);
                return id;
            }));
            assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
            Future<Long> secondRun = pool.submit(second);

            assertThatThrownBy(() -> secondRun.get(1, TimeUnit.SECONDS))
                    .as("먼저 든 쪽이 커밋되기 전에 둘째가 받는 곳의 열린 Issue 찾기를 지나간다")
                    .isInstanceOf(TimeoutException.class);
            release.countDown();
            return new Long[]{firstRun.get(5, TimeUnit.SECONDS), secondRun.get(5, TimeUnit.SECONDS)};
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    private Long deliver(String workflowId) {
        QuFeedSent sent = new QuFeedSent("재고 알림", "한 건입니다", List.of("LOT"), List.of("lot_no"),
                List.of(List.of("A100")), 1, RECIPIENT, LocalDateTime.now(), workflowId, "caller1");
        return quFeedThreads.recordSentNotification(universeId, "caller1",
                new QuFeedThreadService.QuFeedDelivery(key(workflowId), RECIPIENT, null), null,
                "[Notification] 받는 곳 " + RECIPIENT, sent);
    }

    // 보낼 때 줄을 남기지 못한 배달의 응답 — 그 받는 곳의 열린 Issue 를 찾고, 없으면 연다.
    private Long respond(String workflowId) {
        return quFeedThreads.respondToNotification(universeId, "resp-a",
                new QuFeedThreadService.QuFeedDelivery(key(workflowId), RECIPIENT, null),
                "[Notification] 받는 곳 " + RECIPIENT, workflowId, "[기록] 확인", null);
    }

    private static String key(String workflowId) {
        return workflowId + ":0:1762300800:" + RECIPIENT;
    }

    private static Long call(Callable<Long> step) {
        try {
            return step.call();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
