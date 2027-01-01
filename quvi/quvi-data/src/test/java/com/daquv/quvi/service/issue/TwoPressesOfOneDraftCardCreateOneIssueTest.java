package com.daquv.quvi.service.issue;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.issue.IssueCreateRequest;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.exception.BusinessException;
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
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 같은 초안 카드의 누름 둘이 함께 들어와도 Issue 는 하나만 생긴다: 먼저 잡은 쪽이 커밋하기 전까지 다른 쪽은
 * 기다리고, 커밋 뒤에는 거절된다.
 *
 * <p>테스트-관리 트랜잭션을 끈다({@code NOT_SUPPORTED}) — 두 트랜잭션이 각자 커밋해야 끼어들기가 재현된다.
 *
 * Rule: ISS-I4
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class TwoPressesOfOneDraftCardCreateOneIssueTest extends BaseIntegrationTest {

    @Autowired private IssueService issueService;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    private Long universeId;

    @BeforeEach
    void setUp() {
        // 잠글 Universe 행이 있어야 한다 — 롤백을 끈 DB 는 다른 클래스와 함께 쓰므로 이 클래스의 행만 만들고 지운다.
        universeId = universeRepository.save(Universe.builder().name("draft-card-race").build()).getUniverseId();
    }

    @AfterEach
    void tearDown() {
        issueService.deleteUniverse(universeId);
        universeRepository.deleteById(universeId);
    }

    @Test
    void theSecondPressWaitsForTheFirstCommitAndIsRejected() throws Exception {
        CountDownLatch created = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        Future<Long> secondPress;
        try {
            Future<Long> firstPress = pool.submit(() -> new TransactionTemplate(transactionManager).execute(s -> {
                Long id = press();
                created.countDown();
                await(release);
                return id;
            }));
            assertThat(created.await(5, TimeUnit.SECONDS)).isTrue();
            secondPress = pool.submit(this::press);

            assertThatThrownBy(() -> secondPress.get(1, TimeUnit.SECONDS))
                    .as("먼저 든 누름이 커밋되기 전에 둘째 누름이 같은 카드 판정을 지나간다")
                    .isInstanceOf(TimeoutException.class);
            release.countDown();
            firstPress.get(5, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }

        assertThatThrownBy(() -> secondPress.get(5, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class).hasCauseInstanceOf(BusinessException.class);
        assertThat(issueService.search(universeId, null, 0, 50).total()).isEqualTo(1);
    }

    private Long press() {
        return issueService.create(new IssueService.Actor("card-presser", universeId, false),
                new IssueCreateRequest("카드에서", null, "BUSINESS_REQUEST", null, null, null, true, "draft-race-1")).id();
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
