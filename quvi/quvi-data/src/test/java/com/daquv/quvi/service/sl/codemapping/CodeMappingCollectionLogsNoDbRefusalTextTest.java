package com.daquv.quvi.service.sl.codemapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.CodeCollection;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.repository.CodeAutoValueRepository;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.federation.FederationQueryExecutor.FederationException;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessShapingService;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * Purpose: invariant — 운영자가 쓴 Code Mapping 수집 문장을 DB 가 거부하면, 그 거부 원문은 텍스트 로그에 남지 않는다. DB 오류는
 * 문장 조각과 조건 값을 되풀이하므로 거절 줄에는 원문 길이와 SQLState 만 남고, 원문은 운영자가 읽는 수집 상태에만 간다.
 *
 * Rule: DM-I6
 */
@Isolated
@ExtendWith(MockitoExtension.class)
class CodeMappingCollectionLogsNoDbRefusalTextTest {

    private static final String OPERATOR = "curator";
    private static final Long MAPPING_ID = 1L;
    private static final Long COLLECTION_ID = 900L;
    private static final DbSource CONNECTION = DbSource.builder().id(10L).dbType(DbType.POSTGRESQL).build();

    /** DB 가 오류 문구에 되풀이한 조건 값 — 로그 어디에도 나오면 안 된다. */
    private static final String FRAGMENT = "ZxqLee";
    private static final String RAW = "syntax error at or near \"" + FRAGMENT + "\": WHERE name = '" + FRAGMENT + "'";

    // 자동 수집도 같은 package 의 logger 로 찍는다 — 수집과 그것을 부른 쪽을 함께 본다.
    private final Logger logger = (Logger) LoggerFactory.getLogger(CodeMappingCollectionService.class.getPackageName());
    private CodeMapping mapping;
    private Level levelBefore;
    private ListAppender<ILoggingEvent> appender;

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
    @Spy private TransactionTemplate transaction = new TransactionTemplate(mock(PlatformTransactionManager.class));

    @InjectMocks
    private CodeMappingCollectionService service;

    @BeforeEach
    void setUp() {
        appender = new ListAppender<>();
        appender.start();
        levelBefore = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        logger.addAppender(appender);
        mapping = CodeMapping.builder().columnHint("status").collectionQuery("SELECT name, code_value FROM dict")
                .collectionOperatorUserId(OPERATOR).universeId(10L).schedule("0 0 3 * * *").build();
        ReflectionTestUtils.setField(mapping, "id", MAPPING_ID);
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(mapping));
        when(codeMappingStatusService.ensureCollection(any(), anyString())).thenReturn(COLLECTION_ID);
        when(sourcePlanner.plan(anyString(), any(), any(), any())).thenReturn(new StatementSourcePlanner.Single(CONNECTION));
        lenient().when(physicalSqlGateway.unshaped(anyString(), any(), anyString(), anyString()))
                .thenAnswer(inv -> ExecutableSqlFixtures.of(inv.getArgument(0)));
    }

    @AfterEach
    void detach() {
        logger.detachAppender(appender);
        logger.setLevel(levelBefore);
    }

    @Test
    void aRefusedCollectionStatementLogsLengthAndSqlStateButNotItsText() {
        String detail = "Query Execution Failed: " + RAW;
        when(sqlExecutor.execute(any(), same(CONNECTION), any(), any(), any()))
                .thenThrow(new StatementRefusedException(detail, new SQLException(RAW, "42601")));

        assertThatThrownBy(() -> service.collect(MAPPING_ID)).hasMessageContaining(FRAGMENT);

        verify(codeMappingStatusService).updateCollectionStatus(eq(COLLECTION_ID), eq("failed"), contains(FRAGMENT));
        assertThat(lines()).anyMatch(line -> line.contains("chars=" + detail.length()) && line.contains("sqlState=42601"))
                .noneMatch(line -> line.contains(FRAGMENT));
    }

    @Test
    void aRefusedPieceOfASplitCollectionStatementIsNotLoggedEither() {
        when(sourcePlanner.plan(anyString(), any(), any(), any())).thenReturn(new StatementSourcePlanner.FederationSql(
                new FederationSqlRunner.Prepared(null, Map.of())));
        when(federationSqlRunner.run(any(), any(), any(), anyString(), anyString(), any(), anyBoolean()))
                .thenThrow(new FederationSqlRunner.ExtractionRefused(RAW,
                        new FederationException(FederationException.Kind.EXTRACTION_FAILED, RAW,
                                new StatementRefusedException(RAW, new SQLException(RAW, "42601")))));

        assertThatThrownBy(() -> service.collect(MAPPING_ID)).hasMessageContaining(FRAGMENT);

        assertThat(lines()).anyMatch(line -> line.contains("sqlState=42601")).noneMatch(line -> line.contains(FRAGMENT));
    }

    @Test
    void theAutomaticCollectionThatRanItDoesNotLogTheTextEither() {
        when(sqlExecutor.execute(any(), same(CONNECTION), any(), any(), any()))
                .thenThrow(new StatementRefusedException(RAW, new SQLException(RAW, "42601")));
        LocalDateTime now = LocalDateTime.of(2026, 10, 16, 3, 0, 30);
        Universe universe = Universe.builder().name("u").build();
        ReflectionTestUtils.setField(universe, "universeId", 10L);
        LayerVersion main = LayerVersion.builder().universeId(10L).build();
        ReflectionTestUtils.setField(main, "versionId", 70L);
        UniverseRepository universes = mock(UniverseRepository.class);
        when(universes.findAll()).thenReturn(List.of(universe));
        when(universes.findById(10L)).thenReturn(Optional.of(universe));
        SlVersionService versions = mock(SlVersionService.class);
        when(versions.findMainVersionForUniverse(10L)).thenReturn(Optional.of(main));
        when(codeMappingRepository.findByVersionIdOrderByColumnHint(70L)).thenReturn(List.of(mapping));
        when(codeCollectionRepository.findById(COLLECTION_ID)).thenReturn(Optional.of(
                CodeCollection.builder().id(COLLECTION_ID).lastCollectedAt(now.minusDays(1)).build()));
        when(codeCollectionRepository.claimAfter(any(), any(), any())).thenReturn(1);

        new CodeMappingAutoCollector(universes, versions, codeMappingRepository, codeCollectionRepository,
                codeMappingStatusService, service).runTick(now);

        assertThat(lines()).filteredOn(line -> line.contains("sqlState=42601")).hasSize(2);
        assertThat(lines()).noneMatch(line -> line.contains(FRAGMENT));
    }
    private List<String> lines() {
        List<String> lines = new ArrayList<>();
        for (ILoggingEvent event : appender.list) {
            assertThat(event.getThrowableProxy()).isNull();
            lines.add(event.getFormattedMessage());
        }
        return lines;
    }
}
