package com.daquv.quvi.service.sl.io;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sl.ColumnDescriptionHelper;
import com.daquv.quvi.service.sl.ExportScope;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.SemanticNamespace;
import com.daquv.quvi.service.sl.SlAnalyzerContext;
import com.daquv.quvi.service.sl.SlCascadeService;
import com.daquv.quvi.service.sl.SlPayloadSourceResolver;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.universe.UniverseService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.daquv.quvi.service.sl.SlTestFixtures.UNIVERSE_SOURCE_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.VERSION_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.createTableFull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — JSON 가져오기가 대상 DB 의 컬럼을 읽지 못하면 컬럼 대조를 건너뛴 warning 은 정해진 문구와 오류 ID 로
 *          끝나고, 드라이버·연결의 원문은 같은 ID 를 실은 ERROR log 줄에만 있다. 사람이 고칠 거절(4xx)의 문장은 그대로 남는다.
 *
 * Rule: SS-I9
 */
// log 를 붙잡으므로 옆 클래스와 같이 돌지 않는다.
@Isolated
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ImportColumnReadFailureHidesRawTextTest {

    private static final Long UNIVERSE_ID = 900L;
    private static final Long CONNECTION_ID = 1L;
    private static final String RAW = "컬럼 조회 실패 (connectionId=1, table=ORDERS, schema=dbo): "
            + "Login failed for user 'svc' at 10.0.0.5:1433";
    private static final Pattern ERROR_ID = Pattern.compile("\\(오류 ID: ([0-9a-f-]{36})\\)$");

    @Mock private SemanticTableRepository tableRepository;
    @Mock private SemanticColumnRepository columnRepository;
    @Mock private SemanticExpressionRepository expressionRepository;
    @Mock private SemanticJoinRepository joinRepository;
    @Mock private SemanticAccessRuleRepository accessRuleRepository;
    @Mock private DocumentQueryRepository documentQueryRepository;
    @Mock private LayerVersionRepository versionRepository;
    @Mock private SlVersionService slVersionService;
    @Mock private UniverseService universeService;
    @Mock private InformationSchemaService informationSchemaService;
    @Mock private SemanticLayerService semanticLayerService;
    @Mock private SqlServiceFactory sqlServiceFactory;
    @Mock private SlCascadeService cascadeService;
    @Mock private TextStoreService textStoreService;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private EntityManager entityManager;
    @Mock private ColumnDescriptionHelper columnDescriptionHelper;
    @Mock private SlPayloadSourceResolver sourceResolver;
    @Mock private SemanticNamespace semanticNamespace;
    @Mock private SlAnalyzerContext slAnalyzerContext;
    @Mock private VersionWriteGuard versionWriteGuard;
    @Mock private SemanticContexts semanticContexts;
    @Spy private TransactionTemplate transactionTemplate =
            new TransactionTemplate(mock(PlatformTransactionManager.class));

    @InjectMocks private SlExportImportService jsonImport;

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void ordersOnAReadableConnection() {
        logger = (Logger) LoggerFactory.getLogger(SlExportImportService.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);

        DbSource sales = DbSource.builder().id(CONNECTION_ID).dbType(DbType.MSSQL)
                .databaseName("sales").schemaName("dbo").build();
        SemanticTable orders = createTableFull(10L, VERSION_ID, "ORDERS", null, "sales", "dbo", "ORDERS");
        when(versionRepository.findById(VERSION_ID))
                .thenReturn(Optional.of(LayerVersion.builder().universeId(UNIVERSE_ID).build()));
        when(universeService.dbConnectionForBinding(UNIVERSE_SOURCE_ID)).thenReturn(Optional.of(sales));
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(orders));
        when(tableRepository.findByVersionIdAndName(VERSION_ID, "ORDERS")).thenReturn(Optional.of(orders));
        when(sourceResolver.resolve(eq(UNIVERSE_ID), any(), any()))
                .thenReturn(new SlPayloadSourceResolver.Resolution(Map.of(), List.of(), false));
    }

    @AfterEach
    void detach() {
        logger.detachAppender(appender);
    }

    @Test
    void theWarningEndsWithTheIdOfTheErrorLineHoldingTheRawText() {
        String warning = skippedComparisonWarning(new BusinessException(ExceptionMessage.INTERNAL_ERROR, RAW));

        assertThat(warning).doesNotContain("10.0.0.5").doesNotContain("svc").doesNotContain("connectionId");
        Matcher id = ERROR_ID.matcher(warning);
        assertThat(id.find()).as("warning 은 찾을 log 줄을 가리켜야 한다: %s", warning).isTrue();
        assertThat(appender.list)
                .as("원문을 남긴 ERROR 줄이 warning 과 같은 ID 를 싣는다")
                .anySatisfy(line -> {
                    assertThat(line.getLevel()).isEqualTo(Level.ERROR);
                    assertThat(line.getFormattedMessage()).contains(id.group(1));
                    assertThat(line.getThrowableProxy().getMessage()).contains(RAW);
                });
    }

    @Test
    void aRefusalTheOperatorCanActOnKeepsItsSentence() {
        String sentence = "테이블 ORDERS 이(가) 여러 스키마에 있어 하나로 정할 수 없습니다. 스키마를 지정하세요: A, B";

        assertThat(skippedComparisonWarning(new BusinessException(ExceptionMessage.INVALID_INPUT, sentence)))
                .endsWith(sentence);
    }

    @SuppressWarnings("unchecked")
    private String skippedComparisonWarning(RuntimeException failure) {
        when(informationSchemaService.getColumns(eq(CONNECTION_ID), any(), any())).thenThrow(failure);

        Map<String, Object> summary = jsonImport.mergeImport(VERSION_ID, Map.of("tables", List.of(Map.of(
                "name", "ORDERS", "tableName", "ORDERS",
                "columns", List.of(Map.of("column", "ID", "name", "ID", "type", "INTEGER"))))), ExportScope.SL);

        return ((List<String>) summary.get("warnings")).stream()
                .filter(w -> w.contains("'ORDERS'") && w.contains("대조를 건너뛰었다"))
                .findFirst().orElseThrow();
    }
}
