package com.daquv.quvi.service.sl.io;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.sl.SlImportRequest;
import com.daquv.quvi.dto.sl.SlImportResultDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DocumentQueryRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.document.DocumentMaskingGuard;
import com.daquv.quvi.service.document.DocumentQueryService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sl.ColumnDescriptionHelper;
import com.daquv.quvi.service.sl.ExportScope;
import com.daquv.quvi.service.sl.SemanticAccessRuleService;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.SemanticNamespace;
import com.daquv.quvi.service.sl.SemanticTablePhysicalTables;
import com.daquv.quvi.service.sl.SlAnalyzerContext;
import com.daquv.quvi.service.sl.SlCascadeService;
import com.daquv.quvi.service.sl.SlPayloadSourceResolver;
import com.daquv.quvi.service.sl.SlValidationService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.TableSourceCommentHelper;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.sl.codemapping.CodeMappingPortabilityService;
import com.daquv.quvi.service.sl.expr.SlExprSourceResolver;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.eval.EvalCasePortabilityService;
import com.daquv.quvi.service.eval.EvalCaseVersionService;
import com.daquv.quvi.service.universe.UniverseService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.daquv.quvi.service.sl.SlTestFixtures.UNIVERSE_SOURCE_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.VERSION_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.createColumn;
import static com.daquv.quvi.service.sl.SlTestFixtures.createTableFull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 가져오기는 Semantic Table 의 컬럼을 그 테이블의 catalog 가 아닌 곳에서 읽지 않는다. 컬럼 조회는
 *          DB Source 가 읽는 catalog 만 보므로, 다른 database 를 가리키는 Semantic Table 을 그 조회로 판정하면 연결 catalog 의
 *          같은 schema·이름 테이블이 근거가 된다. DB 에서 가져오기는 그런 Database 를 거절하고, JSON 가져오기는 그 Semantic
 *          Table 의 컬럼 존재·type 대조를 건너뛰고 알린다.
 *
 * Rule: SL-I6
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ImportReadsOnlyTheTablesCatalogTest {

    private static final Long UNIVERSE_ID = 900L;
    private static final Long CONNECTION_ID = 1L;
    private static final Long TABLE_ID = 10L;

    private final PlatformTransactionManager transactionManager = new PlatformTransactionManager() {
        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
        }

        @Override
        public void rollback(TransactionStatus status) {
        }
    };

    @Mock private SemanticTableRepository tableRepository;
    @Mock private SemanticColumnRepository columnRepository;
    @Mock private SemanticExpressionRepository expressionRepository;
    @Mock private SemanticJoinRepository joinRepository;
    @Mock private SemanticAccessRuleRepository accessRuleRepository;
    @Mock private ObjectProvider<SemanticAccessRuleService> accessRuleRegistration;
    @Mock private SlVersionService slVersionService;
    @Mock private UniverseService universeService;
    @Mock private InformationSchemaService informationSchemaService;
    @Mock private SemanticLayerService semanticLayerService;
    @Mock private SlCascadeService cascadeService;
    @Mock private DocumentQueryRepository documentQueryRepository;
    @Mock private DocumentQueryService documentQueryService;
    @Mock private TextStoreService textStoreService;
    @Mock private StoredValueCipher storedValueCipher;
    @Mock private DocumentMaskingGuard documentMaskingGuard;
    @Mock private LayerVersionRepository versionRepository;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private EntityManager entityManager;
    @Mock private ColumnDescriptionHelper columnDescriptionHelper;
    @Mock private SlPayloadSourceResolver sourceResolver;
    @Mock private SlExprSourceResolver exprSourceResolver;
    @Mock private SlValidationService validationService;
    @Mock private SemanticNamespace semanticNamespace;
    @Mock private SqlServiceFactory sqlServiceFactory;
    @Mock private SlAnalyzerContext slAnalyzerContext;
    @Mock private SemanticService semanticService;
    @Mock private CodeMappingPortabilityService codeMappingPortabilityService;
    @Mock private GlobalScopePortabilityService globalScopePortabilityService;
    @Mock private CustomContextPortabilityService customContextPortability;
    @Mock private EvalCasePortabilityService evalCasePortabilityService;
    @Mock private EvalCaseVersionService evalCaseVersionService;
    @Mock private VersionWriteGuard versionWriteGuard;
    @Mock private TableSourceCommentHelper tableSourceCommentHelper;
    @Mock private SemanticTablePhysicalTables physicalTables;
    @Mock private SemanticContexts semanticContexts;
    @Mock private DbSourceService dbSourceService;
    @Spy private TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);

    @InjectMocks private SlExportImportService jsonImport;

    private SlImportService dbImport;

    private final List<String> columnReads = new ArrayList<>();
    private final List<SemanticColumn> savedColumns = new ArrayList<>();
    private SemanticTable ordersInArchive;
    private SemanticColumn onlyInArchive;

    @BeforeEach
    void connectionReadsSalesWhileTheSemanticTableIsInArchive() {
        dbImport = new SlImportService(informationSchemaService, tableRepository, columnRepository, cascadeService,
                columnDescriptionHelper, tableSourceCommentHelper, versionRepository, universeService,
                versionWriteGuard, eventPublisher, physicalTables, expressionRepository, joinRepository,
                semanticContexts, dbSourceService, transactionManager);

        DbSource sales = DbSource.builder().id(CONNECTION_ID).dbType(DbType.MSSQL)
                .databaseName("sales").schemaName("dbo").build();
        when(dbSourceService.findById(CONNECTION_ID)).thenReturn(Optional.of(sales));
        when(versionRepository.findById(VERSION_ID))
                .thenReturn(Optional.of(LayerVersion.builder().universeId(UNIVERSE_ID).build()));
        when(universeService.universeSourceIdFor(eq(UNIVERSE_ID), anyLong())).thenReturn(UNIVERSE_SOURCE_ID);
        when(universeService.dbConnectionForBinding(UNIVERSE_SOURCE_ID)).thenReturn(Optional.of(sales));

        ordersInArchive = createTableFull(TABLE_ID, VERSION_ID, "ORDERS", null, "archive", "dbo", "ORDERS");
        onlyInArchive = createColumn(1L, TABLE_ID, "ONLY_IN_ARCHIVE", ColumnVisibility.INCLUDED, "VARCHAR",
                "ONLY_IN_ARCHIVE");
        when(physicalTables.find(VERSION_ID, UNIVERSE_SOURCE_ID, "archive", "dbo", "ORDERS"))
                .thenReturn(Optional.of(ordersInArchive));
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(VERSION_ID, TABLE_ID))
                .thenReturn(List.of(onlyInArchive));
        when(columnRepository.save(any())).thenAnswer(call -> {
            savedColumns.add(call.getArgument(0));
            return call.getArgument(0);
        });
        when(tableRepository.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));
        when(informationSchemaService.getTables(eq(CONNECTION_ID), any())).thenReturn(List.of());
        // 연결이 읽는 catalog(sales) 의 dbo.ORDERS — Semantic Table 의 archive.dbo.ORDERS 와 이름만 같은 다른 테이블이다.
        when(informationSchemaService.getColumns(eq(CONNECTION_ID), anyString(), any())).thenAnswer(call -> {
            columnReads.add(call.getArgument(1));
            return List.of(
                    DbColumnMetadataDto.builder().columnName("ONLY_IN_SALES").dataType("VARCHAR").build(),
                    DbColumnMetadataDto.builder().columnName("ONLY_IN_ARCHIVE").dataType("INTEGER")
                            .mappedType("INTEGER").build());
        });
    }

    @Test
    void importFromDbRefusesADatabaseTheDbSourceDoesNotRead() {
        assertThatThrownBy(() -> dbImport.importFromDb(VERSION_ID,
                new SlImportRequest(CONNECTION_ID, List.of("ORDERS"), "dbo", "archive")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("archive")
                .hasMessageContaining("sales");

        assertThat(columnReads).as("다른 catalog 의 테이블을 읽지 않는다").isEmpty();
        assertThat(savedColumns).as("연결 catalog 의 컬럼을 이 Semantic Table 에 더하지 않는다").isEmpty();
        assertThat(onlyInArchive.getVisibility()).as("이 Semantic Table 에만 있는 컬럼을 DEPRECATED 로 내리지 않는다")
                .isEqualTo(ColumnVisibility.INCLUDED);
    }

    @Test
    void previewImportRefusesADatabaseTheDbSourceDoesNotRead() {
        assertThatThrownBy(() -> dbImport.previewImport(VERSION_ID,
                new SlImportRequest(CONNECTION_ID, List.of("ORDERS"), "dbo", "archive")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("archive");

        assertThat(columnReads).isEmpty();
    }

    @Test
    void importFromDbTakesTheDbSourcesOwnCatalogWhateverItsCase() {
        when(physicalTables.find(VERSION_ID, UNIVERSE_SOURCE_ID, "SALES", "dbo", "ORDERS")).thenReturn(Optional.empty());

        SlImportResultDto result = dbImport.importFromDb(VERSION_ID,
                new SlImportRequest(CONNECTION_ID, List.of("ORDERS"), "dbo", "SALES"));

        assertThat(result.getTablesCreated()).isEqualTo(1);
        assertThat(savedColumns).extracting(SemanticColumn::getColumn)
                .containsExactly("ONLY_IN_SALES", "ONLY_IN_ARCHIVE");
    }

    @Test
    @SuppressWarnings("unchecked")
    void jsonImportSkipsTheDbComparisonForASemanticTableInAnotherCatalog() {
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(ordersInArchive));
        when(tableRepository.findByVersionIdAndName(VERSION_ID, "ORDERS")).thenReturn(Optional.of(ordersInArchive));
        when(sourceResolver.resolve(eq(UNIVERSE_ID), any(), any()))
                .thenReturn(new SlPayloadSourceResolver.Resolution(Map.of(), List.of(), false));

        Map<String, Object> summary = jsonImport.mergeImport(VERSION_ID, Map.of("tables", List.of(Map.of(
                "name", "ORDERS", "tableName", "ORDERS",
                "columns", List.of(Map.of("column", "ONLY_IN_ARCHIVE", "name", "ONLY_IN_ARCHIVE",
                        "type", "VARCHAR"))))), ExportScope.SL);

        assertThat(columnReads).as("다른 catalog 의 테이블을 읽지 않는다").isEmpty();
        assertThat(onlyInArchive.getType()).as("연결 catalog 의 같은 이름 테이블의 type 을 쓰지 않는다")
                .isEqualTo("VARCHAR");
        assertThat((List<String>) summary.get("warnings"))
                .anyMatch(w -> w.contains("'ORDERS'") && w.contains("catalog 'archive'") && w.contains("대조를 건너뛰었다"));
    }
}
