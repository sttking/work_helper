package com.daquv.quvi.service.sl.codemapping;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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

import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.CodeAutoValueRepository;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.PhysicalSqlGateways;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessShapingService;

/**
 * Purpose: invariant — 한 DB Source 에서 도는 Code Mapping 수집 문장은 쓴 그대로 그 DB Source 의 statement rule 판정을 받는다.
 * 어기면 DB 로 나가지 않고 수집이 실패로 남는다.
 *
 * Rule: SX-C7
 */
@ExtendWith(MockitoExtension.class)
class CodeMappingCollectionStatementRuleTest {

    private static final String OPERATOR = "curator";
    private static final Long MAPPING_ID = 1L;
    private static final Long COLLECTION_ID = 900L;
    private static final DbSource CONNECTION =
            DbSource.builder().id(10L).dbType(DbType.POSTGRESQL).statementRules("select-star").build();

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
    @Mock private QueryGuardGateService gate;
    @Spy private TransactionTemplate transaction = new TransactionTemplate(mock(PlatformTransactionManager.class));

    @InjectMocks
    private CodeMappingCollectionService service;

    @BeforeEach
    void setUp() {
        PhysicalSqlGateways.judgingStatementRules(physicalSqlGateway);
        CodeMapping cm = CodeMapping.builder().columnHint("status").collectionQuery("SELECT * FROM dict")
                .collectionOperatorUserId(OPERATOR).universeId(10L).build();
        ReflectionTestUtils.setField(cm, "id", MAPPING_ID);
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(cm));
        when(codeMappingStatusService.ensureCollection(any(), anyString())).thenReturn(COLLECTION_ID);
        when(sourcePlanner.plan(anyString(), any(), any(), any())).thenReturn(new StatementSourcePlanner.Single(CONNECTION));
    }

    @Test
    void aStatementBreakingTheRuleKeepsTheCollectionOffTheCustomerDb() {
        assertThatThrownBy(() -> service.collect(MAPPING_ID)).isInstanceOf(BusinessException.class);

        verify(physicalSqlGateway, never()).unshaped(anyString(), any(), anyString(), anyString());
        verify(sqlExecutor, never()).execute(any(), any(DbSource.class), any(), any(), any());
        verify(codeMappingStatusService).updateCollectionStatus(eq(COLLECTION_ID), eq("failed"), contains("select-star"));
    }
}
