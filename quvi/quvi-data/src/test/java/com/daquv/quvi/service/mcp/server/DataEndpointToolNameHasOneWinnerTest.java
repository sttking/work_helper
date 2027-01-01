package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.SavedSqlSource;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.DataEndpointToolNameRepository;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.service.mcp.server.McpDataEndpointStore.Tool;
import com.daquv.quvi.service.mcp.server.McpDataEndpointStore.ToolNameTaken;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 한 사람의 Data Endpoint 여럿이 같은 도구 이름을 동시에 가지려 하면 DB 가 하나만 받는다: 그 이름이 선 endpoint 는
 * 하나이고 나머지는 이름을 얻지 못했다는 것을 받는다. 다른 사람은 같은 이름을 쓸 수 있고, 도구에서 내리거나 endpoint 를 지우면 그
 * 이름은 다시 비어 있다. 이름을 더는 들고 있지 않은 행의 선점은 그 이름을 막지 않고, 계정을 지우면 행 없이 남은 선점도 함께 간다.
 *
 * <p>테스트-관리 트랜잭션을 끈다({@code NOT_SUPPORTED}) — 켜두면 각 스레드가 남의 커밋을 못 봐 경쟁 자체가 재현되지 않는다.
 *
 * Rule: DL-I20
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestPropertySource(properties = TestDatabases.OWN + TestDatabases.ROLLBACK_OFF + TestDatabases.OPTIONS)
class DataEndpointToolNameHasOneWinnerTest extends BaseIntegrationTest {

    private static final int WRITERS = 6;
    private static final String NAME = "ep_sales";

    @Autowired private McpDataEndpointStore store;
    @Autowired private SavedSqlRepository savedSqlRepository;
    @Autowired private DataEndpointToolNameRepository toolNameRepository;
    @Autowired private SavedSqlBindingService savedSqlBindingService;
    @Autowired private PlatformTransactionManager transactionManager;

    // 커밋된 행이 같은 DB 를 쓰는 다른 클래스에 남지 않게 사람마다 새 id 를 쓰고 끝나면 지운다.
    private final String owner = "tool-name-" + UUID.randomUUID();
    private final String other = "tool-name-" + UUID.randomUUID();

    @AfterEach
    void clean() {
        for (String user : List.of(owner, other)) {
            savedSqlBindingService.deleteAllEndpointSql(user);
            toolNameRepository.deleteByUserId(user);
        }
    }

    @Test
    void concurrentEndpointsOfOnePersonTakingOneNameEndWithOneHolder() throws Exception {
        List<String> endpointIds = new ArrayList<>();
        for (int i = 0; i < WRITERS; i++) {
            endpointIds.add(endpoint(owner));
        }
        CyclicBarrier start = new CyclicBarrier(WRITERS);
        ExecutorService pool = Executors.newFixedThreadPool(WRITERS);
        int won = 0;
        try {
            List<Future<Boolean>> writers = new ArrayList<>();
            for (String endpointId : endpointIds) {
                writers.add(pool.submit(() -> {
                    start.await(60, TimeUnit.SECONDS);
                    try {
                        store.setTool(endpointId, new Tool(NAME, "매출", "지점별 월 매출"));
                        return true;
                    } catch (ToolNameTaken lost) {
                        return false;
                    }
                }));
            }
            for (Future<Boolean> f : writers) {
                won += f.get(60, TimeUnit.SECONDS) ? 1 : 0;
            }
        } catch (ExecutionException e) {
            throw new AssertionError("a loser must get ToolNameTaken, nothing else", e.getCause());
        } finally {
            pool.shutdownNow();
        }

        assertThat(won).isEqualTo(1);
        assertThat(store.list(owner)).filteredOn(e -> e.tool() != null).singleElement()
                .satisfies(e -> assertThat(e.tool()).isEqualTo(new Tool(NAME, "매출", "지점별 월 매출")));
        assertThat(toolNameRepository.findByUserId(owner)).hasSize(1);
    }

    @Test
    void anotherPersonMayUseTheSameName() {
        store.setTool(endpoint(owner), new Tool(NAME, "매출", "d"));

        store.setTool(endpoint(other), new Tool(NAME, "매출", "d"));

        assertThat(store.list(other)).singleElement().satisfies(e -> assertThat(e.tool().name()).isEqualTo(NAME));
    }

    @Test
    void takingTheToolOffOrDeletingTheEndpointFreesTheName() {
        String first = endpoint(owner);
        store.setTool(first, new Tool(NAME, "매출", "d"));
        store.clearTool(first);
        String second = endpoint(owner);
        store.setTool(second, new Tool(NAME, "매출", "d"));

        assertThat(store.delete(second, owner)).isTrue();
        store.setTool(first, new Tool(NAME, "매출", "d"));

        assertThat(store.load(first, owner).orElseThrow().tool().name()).isEqualTo(NAME);
    }

    @Test
    void aClaimLeftByARowThatNoLongerHoldsTheNameDoesNotBlockIt() {
        String first = endpoint(owner);
        store.setTool(first, new Tool(NAME, "매출", "d"));
        // 선점을 거치지 않고 이름이 걷힌 행 — 선점만 남는다.
        new TransactionTemplate(transactionManager).executeWithoutResult(s ->
                savedSqlRepository.setEndpointTool(first, null, null, null));
        String second = endpoint(owner);

        store.setTool(second, new Tool(NAME, "매출", "d"));

        assertThat(store.load(second, owner).orElseThrow().tool().name()).isEqualTo(NAME);
        assertThat(toolNameRepository.findByUserId(owner)).singleElement()
                .satisfies(claim -> assertThat(claim.getBookmarkId())
                        .isEqualTo(savedSqlRepository.findByEndpointId(second).orElseThrow().getBookmarkId()));
    }

    @Test
    void deletingTheAccountSweepsAClaimLeftWithoutItsRow() {
        new TransactionTemplate(transactionManager).executeWithoutResult(s ->
                toolNameRepository.insert(owner, NAME, -1L));

        store.purgeForUserDeletion(owner);

        assertThat(toolNameRepository.findByUserId(owner)).isEmpty();
    }

    // 도구가 아닌 Data Endpoint 하나 — 커밋한다.
    private String endpoint(String user) {
        String endpointId = "endpoint-" + UUID.randomUUID().toString().substring(0, 12);
        new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
            Long bookmarkId = savedSqlRepository.saveAndFlush(SavedSql.builder().userId(user).universeId(1L)
                    .source(SavedSqlSource.ENDPOINT).build()).getBookmarkId();
            savedSqlRepository.assignEndpointId(bookmarkId, endpointId);
        });
        return endpointId;
    }
}
