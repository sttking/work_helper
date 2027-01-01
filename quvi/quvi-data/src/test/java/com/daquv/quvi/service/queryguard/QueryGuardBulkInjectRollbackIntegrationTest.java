package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.entity.QueryGuardStateChangeReason;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.QueryGuardPoolGenerationRepository;
import com.daquv.quvi.repository.QueryGuardSqlRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-10-29 일괄 직접 등록의 tx 가 롤백돼도 새로 만든 행은 별도 tx 로 이미 커밋돼 SAFE 로
 * 남고, 판정측 pool 은 그것을 모르던 결함(#2551). 잠그는 주장: 롤백된 일괄이 만든 행은 본문과 함께 사라지고,
 * 원래 있던 행은 손대지 않으며, 그 연결의 세대가 올라 판정측이 다시 맞춘다.
 *
 * <p>롤백이 커밋 경계에서 일어나야 하므로 테스트-관리 트랜잭션을 끄고, 남긴 행은 직접 지운다.</p>
 */
@TestPropertySource(properties = {
        "quvi.query-guard.enabled=true",
        "quvi.query-guard.execute.timeout-ms=30000",
        TestDatabases.OWN + "yaja-sql-lifecycle" + TestDatabases.OPTIONS
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class QueryGuardBulkInjectRollbackIntegrationTest extends BaseIntegrationTest {

    private static final String NEW_SQL = "SELECT o.id FROM orders o WHERE o.region = 'rollback-new'";
    private static final String KNOWN_SQL = "SELECT o.id FROM orders o WHERE o.region = 'rollback-known'";

    @Autowired private QueryGuardSqlLifecycleService lifecycle;
    @Autowired private QueryGuardSqlRowCreator rowCreator;
    @Autowired private QueryGuardPoolGenerationService generation;
    @Autowired private QueryGuardPoolGenerationRepository generationRepository;
    @Autowired private QueryGuardSqlRepository sqlRepository;
    @Autowired private DbSourceRepository dbConnectionRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private PlatformTransactionManager transactionManager;

    private long connId;
    private final List<Long> leftovers = new ArrayList<>();

    @BeforeEach
    void connection() {
        connId = dbConnectionRepository.save(DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC).status(DbSource.STATUS_ACTIVE)
                .build()).getId();
    }

    @AfterEach
    void cleanUp() {
        sqlRepository.findByDbConnectionIdAndSqlHash(connId, QueryGuardSqlLifecycleService.sqlHash(NEW_SQL, DbType.POSTGRESQL.toDialect()))
                .ifPresent(r -> leftovers.add(r.getId()));
        lifecycle.deleteSqlsWithoutResync(leftovers);
        generationRepository.findById(connId).ifPresent(generationRepository::delete);
        dbConnectionRepository.deleteById(connId);
    }

    @Test
    @DisplayName("롤백된 일괄 직접 등록이 새로 만든 행은 남지 않고, 원래 있던 행은 그대로이며, 세대가 오른다")
    void rolledBackBulkLeavesNoNewSafeRow() {
        QueryGuardSql known = rowCreator.create(connId, KNOWN_SQL, QueryGuardSqlLifecycleService.sqlHash(KNOWN_SQL, DbType.POSTGRESQL.toDialect()),
                QueryGuardSqlState.CANDIDATE, QueryGuardStateChangeReason.GATE_PASS);
        leftovers.add(known.getId());
        long before = generation.current(connId);

        List<Long> handled = new ArrayList<>();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            handled.addAll(lifecycle.injectSafeBulk(connId, List.of(NEW_SQL, KNOWN_SQL), "user1").injectedIds());
            status.setRollbackOnly(); // 일괄이 행을 만든 뒤 그 tx 가 실패한 것과 같다
        });

        long newId = handled.get(0);
        assertThat(sqlRepository.findById(newId)).isEmpty();
        assertThat(textStoreService.read(TextStoreEntityType.YAJA_SQL, String.valueOf(newId),
                QueryGuardSqlLifecycleService.FIELD_SQL)).isNull();
        assertThat(sqlRepository.findById(known.getId())).get()
                .extracting(QueryGuardSql::getState).isEqualTo(QueryGuardSqlState.CANDIDATE);
        assertThat(generation.current(connId)).isEqualTo(before + 1);
    }
}
