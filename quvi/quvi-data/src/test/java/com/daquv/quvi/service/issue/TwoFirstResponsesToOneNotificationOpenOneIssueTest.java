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

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 보낼 때 줄을 남기지 못한 배달의 첫 응답 둘이 함께 들어와도 QuFeed Issue 는 하나만 열린다: 먼저 잡은
 * 쪽이 커밋하기 전까지 다른 쪽은 기다리고, 커밋 뒤에는 먼저 연 Issue 에 댓글로 붙는다.
 *
 * <p>테스트-관리 트랜잭션을 끈다({@code NOT_SUPPORTED}) — 두 트랜잭션이 각자 커밋해야 끼어들기가 재현된다.
 *
 * Rule: ISS-I14
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class TwoFirstResponsesToOneNotificationOpenOneIssueTest extends BaseIntegrationTest {

    private static final String KEY = "wf-race:0:1762300800:생산관리팀";

    @Autowired private IssueService issueService;
    @Autowired private QuFeedThreadService quFeedThreads;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    private Long universeId;

    @BeforeEach
    void setUp() {
        // 잠글 Universe 행이 있어야 한다 — 롤백을 끈 DB 는 다른 클래스와 함께 쓰므로 이 클래스의 행만 만들고 지운다.
        universeId = universeRepository.save(Universe.builder().name("qufeed-race").build()).getUniverseId();
    }

    @AfterEach
    void tearDown() {
        issueService.deleteUniverse(universeId);
        universeRepository.deleteById(universeId);
    }

    @Test
    void theSecondFirstResponseWaitsForTheFirstCommitAndJoinsItsIssue() throws Exception {
        CountDownLatch responded = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Long firstIssue;
        Future<Long> secondResponse;
        try {
            Future<Long> firstResponse = pool.submit(() -> new TransactionTemplate(transactionManager).execute(s -> {
                Long id = respond("resp-a");
                responded.countDown();
                await(release);
                return id;
            }));
            assertThat(responded.await(5, TimeUnit.SECONDS)).isTrue();
            secondResponse = pool.submit(() -> respond("resp-b"));

            assertThatThrownBy(() -> secondResponse.get(1, TimeUnit.SECONDS))
                    .as("먼저 든 응답이 커밋되기 전에 둘째 응답이 알림의 Issue 찾기를 지나간다")
                    .isInstanceOf(TimeoutException.class);
            release.countDown();
            firstIssue = firstResponse.get(5, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }

        assertThat(secondResponse.get(5, TimeUnit.SECONDS)).isEqualTo(firstIssue);
        assertThat(issueService.get(universeId, firstIssue).events())
                .filteredOn(e -> "COMMENTED".equals(e.type())).hasSize(2);
    }

    private Long respond(String who) {
        return quFeedThreads.respondToNotification(universeId, who,
                new QuFeedThreadService.QuFeedDelivery(KEY, "생산관리팀", null), "[Notification] 받는 곳 생산관리팀", "wf-race",
                "[기록] 확인", null);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
