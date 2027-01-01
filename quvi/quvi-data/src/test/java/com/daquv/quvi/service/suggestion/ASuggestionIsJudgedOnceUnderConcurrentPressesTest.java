package com.daquv.quvi.service.suggestion;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.bootstrap.SchedulerLockSentinelInitializer;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.dto.suggestion.Suggestion.Source;
import com.daquv.quvi.dto.suggestion.Suggestion.Status;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.TestDatabases;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — <b>한 Suggestion 은 한 번만 판정된다, 같은 순간에 눌려도.</b> 같은 Suggestion 을 동시에 반영하려 하면
 * 하나만 편집에 들어가고, 반영이 도는 동안의 버림은 거절된다. 한 turn 목록의 서로 다른 Suggestion 을 동시에 판정해도 어느
 * 판정도 미판정으로 되돌아가지 않는다.
 *
 * <p>테스트-관리 트랜잭션을 끈다 — 판정끼리의 겹침은 커밋된 목록과 실제 행 lock 이 있어야 재현된다.
 *
 * Rule: SG-I12
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class ASuggestionIsJudgedOnceUnderConcurrentPressesTest extends BaseIntegrationTest {

    private static final int PRESSES = 8;

    @Autowired private SuggestionStore store;
    @Autowired private SuggestionReviewService reviewService;
    @Autowired private SchedulerLockSentinelInitializer sentinels;

    private final Long universe = 9_300_000L + (System.nanoTime() % 100_000);

    @BeforeEach
    void sentinelRows() {
        sentinels.run(null);
    }

    @AfterEach
    void clear() {
        store.deleteUniverse(universe);
    }

    private Suggestion append(String workflowId) {
        return store.append(new Suggestion(Source.SQL_AGENT, 0, universe, workflowId, "asker", "EditColumn",
                Map.of("columnName", "ACCT.STAT_CD"), "ACCT.STAT_CD", "이유", null, List.of(), Status.PENDING,
                null, null, null, null, LocalDateTime.now()));
    }

    @Test
    void pressesOnTheSameSuggestionLetOnlyOneApplyIn() throws Exception {
        String id = append("wf-same").id();
        AtomicInteger claimed = new AtomicInteger();

        pressTogether(i -> {
            try {
                reviewService.claim(universe, id);
                claimed.incrementAndGet();
            } catch (BusinessException refused) {
                // 두 번째 누름 — 아무것도 쓰기 전에 거절된다
            }
        });

        assertThat(claimed).hasValue(1);
        assertThatThrownBy(() -> reviewService.resolve(universe, id, Status.DISMISSED, "사유", "op2", null))
                .isInstanceOf(BusinessException.class);

        reviewService.resolve(universe, id, Status.APPLIED, null, "op1", "op-branch");
        assertThat(reviewService.require(universe, id).status()).isEqualTo(Status.APPLIED);
        assertThatThrownBy(() -> reviewService.claim(universe, id)).isInstanceOf(BusinessException.class);
    }

    @Test
    void aReleasedApplyCanBePressedAgain() {
        String id = append("wf-release").id();

        reviewService.claim(universe, id);
        reviewService.release(universe, id);

        assertThat(reviewService.claim(universe, id).status()).isEqualTo(Status.PENDING);
    }

    @Test
    void judgmentsOnOneTurnsSuggestionsAtTheSameMomentAllSurvive() throws Exception {
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < PRESSES; i++) ids.add(append("wf-list").id());

        pressTogether(i -> reviewService.resolve(universe, ids.get(i), Status.DISMISSED, "사유 " + i, "op" + i, null));

        assertThat(store.listTurn(universe, "wf-list")).extracting(Suggestion::status)
                .hasSize(PRESSES).containsOnly(Status.DISMISSED);
    }

    private static void pressTogether(IntConsumer press) throws Exception {
        CyclicBarrier together = new CyclicBarrier(PRESSES);
        ExecutorService pool = Executors.newFixedThreadPool(PRESSES);
        try {
            List<Future<Object>> presses = new ArrayList<>();
            for (int i = 0; i < PRESSES; i++) {
                int presser = i;
                presses.add(pool.submit(() -> {
                    together.await(10, TimeUnit.SECONDS);
                    press.accept(presser);
                    return null;
                }));
            }
            for (Future<Object> p : presses) p.get(60, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }
}
