package com.daquv.quvi.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BiConsumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.UniverseConfig;

/**
 * Purpose: invariant — 아직 설정 행이 없는 Universe 에 여러 쓰기가 함께 처음 써도 어느 쓰기도 실패하지 않고, 각자 쓴 칸이 모두
 * 남는다. 첫 행은 자기 트랜잭션에 커밋되므로 이 테스트는 자기 universeId 를 쓰고 직접 치운다.
 */
class FirstWritesToAUniverseConfigRowAllLandTest extends BaseIntegrationTest {

    private static final Long UNIVERSE_ID = 9_000_031L;

    private static final List<BiConsumer<UniverseConfig, String>> COLUMNS = List.of(
            UniverseConfig::setLlmUrl,
            UniverseConfig::setLlmModelName,
            UniverseConfig::setLlmModelType,
            UniverseConfig::setLlmVerbosity,
            UniverseConfig::setLlmEffort,
            UniverseConfig::setDictationModelName,
            UniverseConfig::setWebSearchBackend,
            UniverseConfig::setWebSearchModel);

    @Autowired
    private UniverseConfigRepository repository;
    @Autowired
    private PlatformTransactionManager transactionManager;

    @AfterEach
    void clean() {
        inOwnTransaction(() -> repository.findById(UNIVERSE_ID).ifPresent(repository::delete));
    }

    // 첫 행이 자기 트랜잭션에 커밋되므로, 쓰기와 지우기도 테스트 트랜잭션에 얹히면 그 행의 잠금을 서로 기다린다.
    private void inOwnTransaction(Runnable work) {
        TransactionTemplate own = new TransactionTemplate(transactionManager);
        own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        own.executeWithoutResult(status -> work.run());
    }

    @Test
    void concurrentFirstWritesToANewUniverseAllSucceedAndKeepTheirColumns() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(COLUMNS.size());
        List<Future<?>> results = new ArrayList<>();
        for (int i = 0; i < COLUMNS.size(); i++) {
            BiConsumer<UniverseConfig, String> column = COLUMNS.get(i);
            String value = "v" + i;
            results.add(pool.submit(() -> {
                start.await();
                inOwnTransaction(() -> repository.editRow(UNIVERSE_ID, row -> column.accept(row, value)));
                return null;
            }));
        }
        start.countDown();
        try {
            for (Future<?> result : results) {
                result.get();
            }
        } finally {
            pool.shutdown();
        }

        UniverseConfig row = repository.findById(UNIVERSE_ID).orElseThrow();
        assertThat(List.of(row.getLlmUrl(), row.getLlmModelName(), row.getLlmModelType(), row.getLlmVerbosity(),
                row.getLlmEffort(), row.getDictationModelName(), row.getWebSearchBackend(), row.getWebSearchModel()))
                .containsExactly("v0", "v1", "v2", "v3", "v4", "v5", "v6", "v7");
    }
}
