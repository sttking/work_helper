package com.daquv.quvi.service.sl.codemapping;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.repository.CodeAutoValueRepository;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService.QueryGuardGateDecision;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.universe.UniverseService;

/**
 * Purpose: invariant — 한 DB Source 에서 도는 Code Mapping 수집 문장도 고객 DB 로 나가기 전에 그 DB Source 의 Query Guard
 * 판정을 받는다. 막히면 DB 로 나가지 않고 수집이 실패로 남는다.
 *
 * Rule: YJ-Q029
 */
@ExtendWith(MockitoExtension.class)
class CodeMappingCollectionQueryGuardTest {

    private static final String OPERATOR = "curator";
    private static final Long MAPPING_ID = 1L;
    private static final Long COLLECTION_ID = 900L;
    private static final DbSource CONNECTION = DbSource.builder().id(10L).dbType(DbType.POSTGRESQL).build();

    @Mock private CodeMappingRepository codeMappingRepository;
    @Mock private CodeValueRepository codeValueRepository;
    @Mock private CodeAutoValueRepository codeAutoValueRepository;
    @Mock private CodeMappingStatusService codeMappingStatusService;
    @Mock private SqlExecutor sqlExecutor;
    @Mock private PhysicalSqlGateway physicalSqlGateway;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private StatementSourcePlanner sourcePlanner;
    @Mock private FederationSqlRunner federationSqlRunner;
    @Mock private DesignatedOperator designatedOperator;
    @Mock private CodeCollectionLog collectionLog;
    @Mock private CodeCollectionRepository codeCollectionRepository;
    @Mock private AccessShapingService accessShapingService;
    @Mock private UniverseService universeService;
    @Mock private QueryGuardGateService gate;
    @Spy private TransactionTemplate transaction = new TransactionTemplate(mock(PlatformTransactionManager.class));

    @InjectMocks
    private CodeMappingCollectionService service;

    @BeforeEach
    void setUp() {
        service.setQueryGuardGate(gate);
        CodeMapping cm = CodeMapping.builder().columnHint("status").collectionQuery("SELECT name, code_value FROM dict")
                .collectionOperatorUserId(OPERATOR).universeId(10L).build();
        ReflectionTestUtils.setField(cm, "id", MAPPING_ID);
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(cm));
        when(codeMappingStatusService.ensureCollection(any(), anyString())).thenReturn(COLLECTION_ID);
        when(sourcePlanner.plan(anyString(), any(), any(), any())).thenReturn(new StatementSourcePlanner.Single(CONNECTION));
        when(physicalSqlGateway.unshaped(anyString(), any(), anyString(), anyString()))
                .thenAnswer(inv -> ExecutableSqlFixtures.of(inv.getArgument(0)));
    }

    @Test
    void aBlockedJudgementKeepsTheCollectionQueryOffTheCustomerDb() {
        when(gate.evaluate(anyString(), same(CONNECTION), eq(OPERATOR), any()))
                .thenReturn(QueryGuardGateDecision.blocked("heavy", 10L));

        assertThatThrownBy(() -> service.collect(MAPPING_ID)).isInstanceOf(BusinessException.class);

        verify(sqlExecutor, never()).execute(any(), any(DbSource.class), any(), any(), any());
        verify(codeMappingStatusService).updateCollectionStatus(eq(COLLECTION_ID), eq("failed"),
                contains(QueryGuardGateDecision.ERROR_MESSAGE_PREFIX));
    }

    @Test
    void aPassingJudgementLetsTheCollectionQueryRunOnTheJudgedSource() {
        when(gate.evaluate(anyString(), same(CONNECTION), eq(OPERATOR), any()))
                .thenReturn(QueryGuardGateDecision.skipped("Query Guard disabled for connection"));
        when(sqlExecutor.execute(any(), same(CONNECTION), any(), any(), any())).thenReturn(new SqlResult(
                List.of(new ColumnHeader("name", ColumnType.VARCHAR), new ColumnHeader("code_value", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"활성", "A"})));

        service.collect(MAPPING_ID);

        verify(sqlExecutor).execute(any(), same(CONNECTION), any(), any(), any());
    }
}
