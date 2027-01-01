package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.manifest.ActiveMainManifestCache;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — execute_sql 한 문장이 소스 유도·Access Rule 의 소스 판정·적재명 회피로 semantic table 색인을 여러 번
 *          찾아도 main commit 의 semantic table 은 process 에서 한 번만 읽힌다. branch 는 같은 id 아래서 편집되므로 찾을
 *          때마다 다시 읽고, main 도 쓰기 트랜잭션 안에서 읽은 것은 재사용하지 않는다(merge 도중의 새 main 은 diff 적용 전이다).
 */
class SqlTableResolverMainCacheTest {

    private static final Long MAIN = 10L;
    private static final Long BRANCH = 11L;

    private final AtomicInteger reads = new AtomicInteger();
    private final ActiveMainManifestCache cache = new ActiveMainManifestCache();
    private SqlTableResolver resolver;

    @BeforeEach
    void setUp() {
        SemanticTable orders = SemanticTable.builder().versionId(MAIN).universeSourceId(1L)
                .name("주문").tableName("T_ORDER").build();
        SemanticTableRepository tables = mock(SemanticTableRepository.class);
        when(tables.findByVersionIdOrderByNameAsc(anyLong())).thenAnswer(inv -> {
            reads.incrementAndGet();
            return List.of(orders);
        });

        LayerVersionRepository versions = mock(LayerVersionRepository.class);
        when(versions.findById(MAIN)).thenReturn(Optional.of(version(LayerVersion.MAIN_BRANCH_NAME)));
        when(versions.findById(BRANCH)).thenReturn(Optional.of(version("feature")));

        resolver = new SqlTableResolver(tables, versions, cache);
    }

    @AfterEach
    void leaveTransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(false);
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
    }

    private static LayerVersion version(String branchName) {
        return LayerVersion.builder().universeId(1L).version(1).branchName(branchName)
                .status(LayerVersionStatus.ACTIVE).build();
    }

    /** 한 문장이 거치는 세 조회 — 소스 유도, Access Rule 의 소스 판정, 적재명 회피. */
    private void oneStatement(Long versionId) {
        assertThat(resolver.resolveTables(versionId, Set.of("주문")).tables()).hasSize(1);
        assertThat(resolver.resolveTables(versionId, Set.of("t_order")).tables()).hasSize(1);
        assertThat(resolver.reservedNames(versionId)).containsExactly("주문", "T_ORDER");
    }

    @Test
    @DisplayName("main commit 의 semantic table 은 문장을 몇 번 돌려도 한 번만 읽는다")
    void mainCommitIsReadOnce() {
        for (int i = 0; i < 5; i++) {
            oneStatement(MAIN);
        }

        assertThat(reads).hasValue(1);
    }

    @Test
    @DisplayName("branch 는 찾을 때마다 다시 읽어 편집이 바로 보인다")
    void branchIsReadOnEveryLookup() {
        oneStatement(BRANCH);

        assertThat(reads).hasValue(3);
    }

    @Test
    @DisplayName("무효화한 main 은 다음 조회에서 다시 읽는다")
    void invalidatedMainIsReadAgain() {
        oneStatement(MAIN);

        cache.invalidate(MAIN);
        oneStatement(MAIN);

        assertThat(reads).hasValue(2);
    }

    @Test
    @DisplayName("쓰기 트랜잭션 안에서 읽은 main 은 커밋 뒤 조회에 남지 않는다")
    void mainReadInsideWriteTransactionIsNotKept() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(false);
        resolver.reservedNames(MAIN);

        TransactionSynchronizationManager.setActualTransactionActive(false);
        resolver.reservedNames(MAIN);
        resolver.reservedNames(MAIN);

        assertThat(reads).hasValue(2);
    }

    @Test
    @DisplayName("읽기 전용 트랜잭션 안에서는 main 을 캐시에 넣고 다시 쓴다")
    void readOnlyTransactionUsesCache() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.setCurrentTransactionReadOnly(true);

        oneStatement(MAIN);

        assertThat(reads).hasValue(1);
    }
}
