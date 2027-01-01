package com.daquv.quvi.service.toolpolicy;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.bootstrap.SchedulerLockSentinelInitializer;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService;
import com.daquv.quvi.service.guardrail.GuardrailRule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Tool Policy 와 Guardrail 정책은 문서 한 칸을 읽고-바꾸고-쓰므로, 같은 순간에 서로 다른 항목을 저장해도
 * 어느 저장도 다른 저장의 변경을 지우지 않는다.
 *
 * <p>테스트-관리 트랜잭션을 끈다 — 쓰기끼리의 겹침은 커밋된 저장본과 실제 행 lock 이 있어야 재현된다.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class PolicyDocumentConcurrentWriteTest extends BaseIntegrationTest {

    private static final int WRITERS = 8;

    @Autowired private ToolPolicyService toolPolicy;
    @Autowired private GuardrailPolicyService guardrailPolicy;
    @Autowired private SchedulerLockSentinelInitializer sentinels;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);

    @BeforeEach
    void sentinelRows() {
        sentinels.run(null);
    }

    @AfterEach
    void clear() {
        for (int i = 0; i < WRITERS; i++) {
            toolPolicy.remove(tool(i));
            guardrailPolicy.remove(null, rule(i));
        }
    }

    private String tool(int i) {
        return "ConcurrentPolicyProbe" + i + suffix;
    }

    private String rule(int i) {
        return "cw-" + i + "-" + suffix;
    }

    @Test
    void toolPoliciesSavedAtTheSameMomentAllSurvive() throws Exception {
        saveTogether(i -> toolPolicy.put(tool(i), new ToolPolicyService.Policy(List.of(), List.of(), List.of("u" + i), null)));

        for (int i = 0; i < WRITERS; i++) {
            assertThat(toolPolicy.read().tools()).as("tool %d", i).containsKey(tool(i));
        }
    }

    @Test
    void guardrailRulesSavedAtTheSameMomentAllSurvive() throws Exception {
        GuardrailRule pii = new GuardrailRule(GuardrailRule.Direction.INBOUND, GuardrailRule.Detector.PII,
                GuardrailRule.Action.FLAG, true, List.of(), List.of(), null, null, List.of(), null, List.of());
        saveTogether(i -> guardrailPolicy.put(null, rule(i), pii));

        for (int i = 0; i < WRITERS; i++) {
            assertThat(guardrailPolicy.read(null).rules()).as("rule %d", i).containsKey(rule(i));
        }
    }

    private static void saveTogether(IntConsumer save) throws Exception {
        CyclicBarrier together = new CyclicBarrier(WRITERS);
        ExecutorService pool = Executors.newFixedThreadPool(WRITERS);
        try {
            List<Future<Object>> writes = new ArrayList<>();
            for (int i = 0; i < WRITERS; i++) {
                int writer = i;
                writes.add(pool.submit(() -> {
                    together.await(10, TimeUnit.SECONDS);
                    save.accept(writer);
                    return null;
                }));
            }
            for (Future<Object> write : writes) write.get(60, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }
}
