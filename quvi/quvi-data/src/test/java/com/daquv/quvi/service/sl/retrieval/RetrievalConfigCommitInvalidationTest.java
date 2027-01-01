package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.daquv.quvi.entity.RetrievalConfig;
import com.daquv.quvi.repository.RetrievalConfigRepository;

/**
 * Purpose: invariant — 한 version 의 retrieval 가중치를 바꾼 쓰기가 커밋되면 그 versionId 의 캐시 entry 는 새 값으로
 * 다시 만들어진다. 비운 뒤 커밋 전 사이에 다른 트랜잭션이 옛 행을 읽어 채운 entry 도 남지 않고, retriever 들도 커밋
 * 뒤에 다시 통보받는다.
 *
 * Rule: SV-C7
 */
class RetrievalConfigCommitInvalidationTest {

    private static final Long VERSION = 7L;
    private static final String TABLE = RetrievalDomain.TABLE.value();

    private final RetrievalConfigRepository repository = mock(RetrievalConfigRepository.class);
    private final List<Object> published = new ArrayList<>();
    private final RetrievalConfigService service = new RetrievalConfigService(repository, published::add);

    @BeforeEach
    void beginTransaction() {
        when(repository.findByVersionIdAndDomainAndConfigKey(anyLong(), anyString(), anyString()))
                .thenReturn(Optional.empty());
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void endTransaction() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void readBetweenClearAndCommitDoesNotPinOldWeights() {
        when(repository.findByVersionIdAndDomain(VERSION, TABLE)).thenReturn(List.of(weight(0.3)));
        assertThat(bm25()).hasValue(0.3);

        service.set(VERSION, RetrievalDomain.TABLE, RetrievalConfigKeys.WEIGHT_BM25, 0.9);
        // 커밋 전 — 다른 트랜잭션에는 아직 옛 행이 보이고, 그 조회가 캐시를 다시 채운다.
        assertThat(bm25()).hasValue(0.3);
        published.clear();

        when(repository.findByVersionIdAndDomain(VERSION, TABLE)).thenReturn(List.of(weight(0.9)));
        complete(TransactionSynchronization.STATUS_COMMITTED);

        assertThat(bm25()).as("커밋 뒤에는 새 가중치").hasValue(0.9);
        assertThat(published).as("retriever 들도 커밋 뒤 다시 비운다")
                .containsExactly(new RetrievalConfigChanged(VERSION, RetrievalDomain.TABLE));
    }

    @Test
    void rolledBackWriteLeavesNoUncommittedWeights() {
        when(repository.findByVersionIdAndDomain(VERSION, TABLE)).thenReturn(List.of(weight(0.3)));

        service.set(VERSION, RetrievalDomain.TABLE, RetrievalConfigKeys.WEIGHT_BM25, 0.9);
        // 같은 트랜잭션 안의 조회는 아직 커밋 안 된 행을 본다.
        when(repository.findByVersionIdAndDomain(VERSION, TABLE)).thenReturn(List.of(weight(0.9)));
        assertThat(bm25()).hasValue(0.9);

        when(repository.findByVersionIdAndDomain(VERSION, TABLE)).thenReturn(List.of(weight(0.3)));
        complete(TransactionSynchronization.STATUS_ROLLED_BACK);

        assertThat(bm25()).as("rollback 뒤에는 커밋된 값").hasValue(0.3);
    }

    private OptionalDouble bm25() {
        return service.get(VERSION, RetrievalDomain.TABLE, RetrievalConfigKeys.WEIGHT_BM25);
    }

    private static void complete(int status) {
        List<TransactionSynchronization> synchronizations = TransactionSynchronizationManager.getSynchronizations();
        TransactionSynchronizationManager.clearSynchronization();
        for (TransactionSynchronization s : synchronizations) {
            s.afterCompletion(status);
        }
    }

    private static RetrievalConfig weight(double value) {
        return RetrievalConfig.builder().versionId(VERSION).domain(TABLE)
                .configKey(RetrievalConfigKeys.WEIGHT_BM25).configValue(value).build();
    }
}
