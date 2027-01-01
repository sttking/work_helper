package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.CodeAutoValue;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.repository.CodeAutoValueRepository;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 같은 수집 한 벌을 두 수집이 겹쳐 갈아 끼워도 수집 값은 한 벌만 남는다. 교체는 지우기 전에 수집 행을
 * 잠그므로, 늦은 쪽은 앞선 쪽의 커밋을 기다린 뒤에 지워 앞선 쪽이 넣은 값까지 비운다. 잠그지 않으면 각자 보이는 행만 지우고
 * 둘 다 채워 값 표에 같은 이름이 두 번 나온다 — 사람이 누른 수집은 자동 수집의 회차 잡기를 거치지 않는다.
 */
@ExtendWith(MockitoExtension.class)
class CodeMappingCollectionReplaceWaitsForTheCollectionTest {

    private static final String OPERATOR = "curator";
    private static final Long MAPPING_ID = 1L;
    private static final Long COLLECTION_ID = 900L;
    private static final DbSource CONNECTION = DbSource.builder().id(10L).dbType(DbType.POSTGRESQL).build();

    private final AtomicBoolean open = new AtomicBoolean();

    @Mock private CodeMappingRepository codeMappingRepository;
    @Mock private CodeValueRepository codeValueRepository;
    @Mock private CodeAutoValueRepository codeAutoValueRepository;
    @Mock private CodeMappingStatusService codeMappingStatusService;
    @Mock private SqlExecutor sqlExecutor;
    @Mock private PhysicalSqlGateway physicalSqlGateway;
    @Mock private DesignatedOperator designatedOperator;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private StatementSourcePlanner sourcePlanner;
    @Mock private FederationSqlRunner federationSqlRunner;
    @Mock private CodeCollectionLog collectionLog;
    @Mock private CodeCollectionRepository codeCollectionRepository;
    @Mock private AccessShapingService accessShapingService;
    @Mock private UniverseService universeService;
    @Spy private TransactionTemplate transaction = new TransactionTemplate(new PlatformTransactionManager() {
        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            open.set(true);
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
            open.set(false);
        }

        @Override
        public void rollback(TransactionStatus status) {
            open.set(false);
        }
    });

    @InjectMocks
    private CodeMappingCollectionService service;

    @Test
    void aReplaceThatWaitedOnTheCollectionClearsTheValuesTheEarlierOneCommitted() {
        CodeMapping mapping = CodeMapping.builder().columnHint("status")
                .collectionQuery("SELECT name, code_value FROM dict")
                .collectionOperatorUserId(OPERATOR).universeId(10L).build();
        ReflectionTestUtils.setField(mapping, "id", MAPPING_ID);
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(mapping));
        when(codeMappingStatusService.ensureCollection(any(), anyString())).thenReturn(COLLECTION_ID);
        when(sourcePlanner.plan(anyString(), any(), any(), any())).thenReturn(new StatementSourcePlanner.Single(CONNECTION));
        when(physicalSqlGateway.unshaped(anyString(), any(), anyString(), anyString()))
                .thenAnswer(inv -> ExecutableSqlFixtures.of(inv.getArgument(0)));
        when(sqlExecutor.execute(any(), any(DbSource.class), any(), any(), any())).thenReturn(new SqlResult(
                List.of(new ColumnHeader("name", ColumnType.VARCHAR), new ColumnHeader("code_value", ColumnType.VARCHAR)),
                new ArrayList<>(List.<Object[]>of(new Object[]{"활성", "A"})), false));

        List<CodeAutoValue> stored = new ArrayList<>();
        AtomicBoolean lockedInTheReplace = new AtomicBoolean();
        // 락을 기다리는 동안 앞선 교체가 커밋한다 — 그 값이 이 교체의 지우기에 보인다.
        when(codeCollectionRepository.lockById(COLLECTION_ID)).thenAnswer(inv -> {
            lockedInTheReplace.set(open.get());
            stored.add(CodeAutoValue.builder().collectionId(COLLECTION_ID).name("활성").codeValue("A").build());
            return Optional.empty();
        });
        when(codeAutoValueRepository.deleteByCollectionId(COLLECTION_ID)).thenAnswer(inv -> {
            int removed = stored.size();
            stored.clear();
            return removed;
        });
        when(codeAutoValueRepository.saveAll(anyList())).thenAnswer(inv -> {
            stored.addAll(inv.getArgument(0));
            return inv.getArgument(0);
        });

        service.collect(MAPPING_ID, OPERATOR);

        assertThat(lockedInTheReplace).as("락은 교체 트랜잭션 안에서 잡는다").isTrue();
        assertThat(stored).as("앞선 교체의 값은 지워지고 이 교체의 값 한 벌만 남는다")
                .extracting(CodeAutoValue::getName).containsExactly("활성");
    }
}
