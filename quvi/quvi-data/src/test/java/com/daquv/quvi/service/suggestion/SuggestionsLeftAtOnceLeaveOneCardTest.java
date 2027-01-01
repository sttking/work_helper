package com.daquv.quvi.service.suggestion;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.bootstrap.SchedulerLockSentinelInitializer;
import com.daquv.quvi.dto.suggestion.Suggestion.Source;
import com.daquv.quvi.fixture.TestDatabases;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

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

/**
 * Purpose: invariant — <b>같은 순간에 여러 출처가 같은 이름을 더하자거나 똑같은 고치기를 남겨도 큐에는 하나만 선다.</b> 대기 중인
 * 것과 견주는 일과 붙이는 일이 한 잠금 아래에 있어, 동시에 온 후보가 서로를 못 본 채 둘 다 붙지 않는다.
 *
 * <p>테스트-관리 트랜잭션을 끈다 — 겹침은 커밋된 목록과 실제 행 lock 이 있어야 재현된다.
 *
 * Rule: SG-I20
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class SuggestionsLeftAtOnceLeaveOneCardTest extends BaseIntegrationTest {

    private static final int SOURCES = 8;

    @Autowired private AgentSuggestionService service;
    @Autowired private SuggestionStore store;
    @Autowired private SchedulerLockSentinelInitializer sentinels;

    private final Long universe = 9_400_000L + (System.nanoTime() % 100_000);

    @BeforeEach
    void sentinelRows() {
        sentinels.run(null);
    }

    @AfterEach
    void clear() {
        store.deleteUniverse(universe);
    }

    private AgentSuggestionService.SuggestionTurn suggestionTurn(int i) {
        return new AgentSuggestionService.SuggestionTurn(Source.SQL_AGENT, universe, "wf-" + i, "asker" + i, List.of());
    }

    @Test
    void evalCasesForOneQuestionAtTheSameMomentLeaveOne() throws Exception {
        AtomicInteger left = leaveTogether(i -> service.suggestEvalCase(suggestionTurn(i),
                Map.of("question", "월별 주문 금액", "goldSql", "SELECT " + i + " FROM ORDERS"), "조건을 정했다", null));

        assertThat(left).hasValue(1);
        assertThat(store.listPending(universe)).hasSize(1);
    }

    @Test
    void identicalEditsAtTheSameMomentLeaveOne() throws Exception {
        AtomicInteger left = leaveTogether(i -> service.suggestEdit(suggestionTurn(i), "EditColumn",
                Map.of("columnName", "ACCT.STAT_CD", "description", "02 는 해지"), "늘 뺀다", null));

        assertThat(left).hasValue(1);
        assertThat(store.listPending(universe)).hasSize(1);
    }

    private static AtomicInteger leaveTogether(IntConsumer leave) throws Exception {
        AtomicInteger left = new AtomicInteger();
        CyclicBarrier together = new CyclicBarrier(SOURCES);
        ExecutorService pool = Executors.newFixedThreadPool(SOURCES);
        try {
            List<Future<Object>> calls = new ArrayList<>();
            for (int i = 0; i < SOURCES; i++) {
                int source = i;
                calls.add(pool.submit(() -> {
                    together.await(10, TimeUnit.SECONDS);
                    try {
                        leave.accept(source);
                        left.incrementAndGet();
                    } catch (AgentSuggestionService.Refused refused) {
                        // 먼저 붙은 것을 본 후보 — 아무것도 쓰지 않는다
                    }
                    return null;
                }));
            }
            for (Future<Object> c : calls) c.get(60, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        return left;
    }
}
