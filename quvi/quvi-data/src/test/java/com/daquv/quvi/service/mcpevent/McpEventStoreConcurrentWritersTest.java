package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.mcpevent.McpEventEntry;
import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — MCP Event 저장본을 여럿이 동시에 바꿔도 한쪽의 바꿈이 다른 쪽의 낡은 사본에 덮여 사라지지 않는다: 확인이 쌓은
 * 알림과 client 요청이 남긴 표시가 함께 남고, 운영자들이 같은 Universe 의 조건 목록에 동시에 넣은 요청도 모두 남는다.
 *
 * <p>테스트-관리 트랜잭션을 끈다 — 덮어쓰기는 커밋된 저장본과 실제 행 락이 있어야 재현된다.
 *
 * Rule: MEV-C1
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class McpEventStoreConcurrentWritersTest extends BaseIntegrationTest {

    private static final int WRITERS = 4;
    private static final int ROUNDS = 10;
    private static final String SUB = "concurrent-writers";

    @Autowired private McpEventStore store;
    @Autowired private TextStoreService textStoreService;
    @Autowired private UniverseRepository universeRepository;

    private Long universeId;

    @BeforeEach
    void createUniverse() {
        universeId = universeRepository.save(Universe.builder().name("mcp-event-concurrent-writers").build())
                .getUniverseId();
    }

    @AfterEach
    void removeUniverse() {
        textStoreService.deleteByEntityIdPrefix(TextStoreEntityType.MCP_EVENT_SUB, universeId + ":");
        textStoreService.deleteByEntity(TextStoreEntityType.MCP_EVENT, String.valueOf(universeId));
        universeRepository.deleteById(universeId);
    }

    @Test
    void theTickAndClientRequestsDoNotUndoEachOther() throws Exception {
        McpEventSubscription s = new McpEventSubscription();
        s.setId(SUB);
        s.setUniverseId(universeId);
        store.put(s);

        // 반은 확인 tick 처럼 알림을 쌓고, 반은 client 요청처럼 다른 칸을 센다.
        together(i -> i % 2 == 0
                ? () -> store.change(universeId, SUB, x -> McpEventDispatcher.append(x,
                        JsonNodeFactory.instance.objectNode(), Instant.now()))
                : () -> store.change(universeId, SUB, x -> x.setDeliveryAttempts(x.getDeliveryAttempts() + 1)));

        McpEventSubscription after = store.subscription(universeId, SUB).orElseThrow();
        int each = WRITERS / 2 * ROUNDS;
        assertThat(after.getLastSeq()).as("확인이 쌓은 알림이 낡은 사본에 덮이면 lastSeq 가 되돌아간다").isEqualTo(each);
        assertThat(after.getEvents()).hasSize(each);
        assertThat(after.getDeliveryAttempts()).isEqualTo(each);
    }

    @Test
    void operatorsChangingTheConditionListAtOnceAllLand() throws Exception {
        together(i -> () -> store.changeEntries(universeId, list -> {
            McpEventEntry e = new McpEventEntry();
            e.setId("w" + i + "-" + list.size());
            e.setName(e.getId());
            list.add(e);
        }));

        assertThat(store.entries(universeId)).hasSize(WRITERS * ROUNDS);
    }

    private interface Writer {
        Runnable of(int writer);
    }

    private static void together(Writer writer) throws Exception {
        CyclicBarrier start = new CyclicBarrier(WRITERS);
        ExecutorService pool = Executors.newFixedThreadPool(WRITERS);
        try {
            List<Future<Object>> runs = new ArrayList<>();
            for (int i = 0; i < WRITERS; i++) {
                Runnable write = writer.of(i);
                Callable<Object> run = () -> {
                    start.await(10, TimeUnit.SECONDS);
                    for (int round = 0; round < ROUNDS; round++) write.run();
                    return null;
                };
                runs.add(pool.submit(run));
            }
            for (Future<Object> run : runs) run.get(60, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }
}
