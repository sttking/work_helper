package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.entity.QueryGuardStateChangeReason;
import com.daquv.quvi.fixture.TestDatabases;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.QueryGuardPoolGenerationRepository;
import com.daquv.quvi.repository.QueryGuardSqlRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
 * Purpose: invariant — Query Guard 는 고객 DB 로 나가는 모든 실행 앞뒤에 서고, 그 실행은 부르는 쪽의 읽기 전용 transaction 안에서도
 * 돈다(셰이핑 중 Access Rule 값 조회, Code Mapping 미리보기). 그 자리에서 판정이 바꾼 pool 상태는 남고, 부르는 쪽 transaction 은
 * 그대로 commit 된다.
 *
 * <p>commit 경계를 봐야 하므로 테스트-관리 트랜잭션을 끄고, 남긴 행은 직접 지운다.</p>
 *
 * Rule: YJ-Q029
 */
@TestPropertySource(properties = {
        "quvi.query-guard.enabled=true",
        "quvi.query-guard.execute.timeout-ms=30000",
        TestDatabases.OWN + "yaja-sql-lifecycle" + TestDatabases.OPTIONS
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class QueryGuardGateInsideCallerTransactionIntegrationTest extends BaseIntegrationTest {

    private static final String SQL = "SELECT o.id FROM orders o WHERE o.region = 'inside-read-only'";

    @Autowired private QueryGuardSqlLifecycleService lifecycle;
    @Autowired private QueryGuardSqlRowCreator rowCreator;
    @Autowired private QueryGuardSqlRepository sqlRepository;
    @Autowired private QueryGuardPoolGenerationRepository generationRepository;
    @Autowired private DbSourceRepository dbConnectionRepository;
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
        lifecycle.deleteSqlsWithoutResync(leftovers);
        generationRepository.findById(connId).ifPresent(generationRepository::delete);
        dbConnectionRepository.deleteById(connId);
    }

    @Test
    void aLivePassInsideAReadOnlyCallerIsKeptAndTheCallerStillCommits() {
        QueryGuardSql pending = rowCreator.create(connId, SQL, QueryGuardSqlLifecycleService.sqlHash(SQL, DbType.POSTGRESQL.toDialect()),
                QueryGuardSqlState.PENDING, QueryGuardStateChangeReason.GATE_PASS);
        leftovers.add(pending.getId());

        TransactionTemplate readOnly = new TransactionTemplate(transactionManager);
        readOnly.setReadOnly(true);
        readOnly.executeWithoutResult(status -> {
            // 실측을 잇는 게이트의 순서 그대로 — 행을 읽고 상태를 바꾼다.
            QueryGuardSql seen = lifecycle.findById(pending.getId());
            lifecycle.transition(seen, QueryGuardSqlState.CANDIDATE, QueryGuardStateChangeReason.LIVE_PASS, null, null);
        });

        assertThat(sqlRepository.findById(pending.getId())).get()
                .extracting(QueryGuardSql::getState).isEqualTo(QueryGuardSqlState.CANDIDATE);
    }
}
