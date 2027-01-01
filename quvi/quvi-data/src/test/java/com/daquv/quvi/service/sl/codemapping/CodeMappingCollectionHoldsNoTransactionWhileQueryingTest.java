package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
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
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-10-29 (#2551), Code Mapping 수집이 고객 DB 의 수집 쿼리 응답을 DB 트랜잭션 안에서 기다려, 그 사이
 *          REQUIRES_NEW 인 수집 상태·기록이 두 번째 커넥션을 요구했다. 수집이 풀 크기만큼 동시에 눌리면 서로 막을 수 있었다.
 *
 *          잠그는 주장: <b>수집 쿼리는 트랜잭션 밖에서 돌고, 옛 수집 값을 지우고 새 값을 넣는 교체만 한 트랜잭션이며, 성공
 *          상태는 그 교체가 커밋된 뒤에 남는다.</b>
 */
@ExtendWith(MockitoExtension.class)
class CodeMappingCollectionHoldsNoTransactionWhileQueryingTest {

    private static final String OPERATOR = "curator";
    private static final Long MAPPING_ID = 1L;
    private static final Long COLLECTION_ID = 900L;
    private static final DbSource CONNECTION = DbSource.builder().id(10L).dbType(DbType.POSTGRESQL).build();

    /** 트랜잭션이 열려 있는 동안만 참이다. */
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
    void theCollectionQueryRunsOutsideATransactionAndOnlyTheReplaceIsOne() {
        CodeMapping mapping = CodeMapping.builder().columnHint("status")
                .collectionQuery("SELECT name, code_value FROM dict")
                .collectionOperatorUserId(OPERATOR).universeId(10L).build();
        ReflectionTestUtils.setField(mapping, "id", MAPPING_ID);
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(mapping));
        when(codeMappingStatusService.ensureCollection(any(), anyString())).thenReturn(COLLECTION_ID);
        when(sourcePlanner.plan(anyString(), any(), any(), any())).thenReturn(new StatementSourcePlanner.Single(CONNECTION));
        when(physicalSqlGateway.unshaped(anyString(), any(), anyString(), anyString()))
                .thenAnswer(inv -> ExecutableSqlFixtures.of(inv.getArgument(0)));

        List<String> seen = new ArrayList<>();
        when(sqlExecutor.execute(any(), any(DbSource.class), any(), any(), any())).thenAnswer(call -> {
            seen.add("query:" + open.get());
            return new SqlResult(
                    List.of(new ColumnHeader("name", ColumnType.VARCHAR), new ColumnHeader("code_value", ColumnType.VARCHAR)),
                    new ArrayList<>(List.<Object[]>of(new Object[]{"활성", "A"})), false);
        });
        when(codeAutoValueRepository.deleteByCollectionId(anyLong())).thenAnswer(call -> {
            seen.add("delete:" + open.get());
            return 1;
        });
        when(codeAutoValueRepository.saveAll(anyList())).thenAnswer(call -> {
            seen.add("save:" + open.get());
            return call.getArgument(0);
        });
        doAnswer(call -> {
            seen.add("success:" + open.get());
            return null;
        }).when(codeMappingStatusService).updateCollectionStatus(eq(COLLECTION_ID), eq("success"), anyString());

        service.collect(MAPPING_ID, OPERATOR);

        assertThat(seen).as("수집 쿼리는 트랜잭션 밖, 교체는 한 트랜잭션 안, 성공 상태는 그 커밋 뒤")
                .containsExactly("query:false", "delete:true", "save:true", "success:false");
    }

    @Test
    void collectDeclaresNoTransaction() throws Exception {
        assertThat(CodeMappingCollectionService.class.getMethod("collect", Long.class)
                .isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(CodeMappingCollectionService.class.getMethod("collect", Long.class, String.class)
                .isAnnotationPresent(Transactional.class)).isFalse();
    }
}
