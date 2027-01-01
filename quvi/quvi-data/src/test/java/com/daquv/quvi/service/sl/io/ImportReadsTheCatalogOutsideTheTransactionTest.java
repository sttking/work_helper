package com.daquv.quvi.service.sl.io;

import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.sl.SlImportRequest;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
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
import java.util.concurrent.atomic.AtomicBoolean;

import static com.daquv.quvi.service.sl.SlTestFixtures.UNIVERSE_SOURCE_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.VERSION_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.createTable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-11-29 (#8469), DB 에서 가져오기·그 미리보기·JSON 가져오기가 quvi DB 트랜잭션을 연 채 테이블마다 고객 DB
 *          카탈로그를 읽었다. 느린 DB Source 에서 테이블이 많으면 그동안 quvi DB 연결과 쓴 사람 기록이 붙들려 연결 풀이 마를 수 있었다.
 *
 *          잠그는 주장: <b>고객 DB 카탈로그(테이블 comment·컬럼) 조회는 트랜잭션 밖에서 돌고, 쓴 사람 기록과 Semantic Layer
 *          쓰기만 그 뒤에 연 트랜잭션 안에 있다.</b>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ImportReadsTheCatalogOutsideTheTransactionTest {

    private static final Long UNIVERSE_ID = 900L;
    private static final Long CONNECTION_ID = 1L;
    private static final Long TABLE_ID = 10L;

    /** 트랜잭션이 열려 있는 동안만 참이다. */
    private final AtomicBoolean open = new AtomicBoolean();
    private final List<String> seen = new ArrayList<>();

    private final PlatformTransactionManager transactionManager = new PlatformTransactionManager() {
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

    @BeforeEach
    void catalogAndWritesRecordWhetherATransactionIsOpen() {
        dbImport = new SlImportService(informationSchemaService, tableRepository, columnRepository, cascadeService,
                columnDescriptionHelper, tableSourceCommentHelper, versionRepository, universeService,
                versionWriteGuard, eventPublisher, physicalTables, expressionRepository, joinRepository,
                semanticContexts, dbSourceService, transactionManager);

        when(versionRepository.findById(VERSION_ID))
                .thenReturn(Optional.of(LayerVersion.builder().universeId(UNIVERSE_ID).build()));
        when(universeService.universeSourceIdFor(eq(UNIVERSE_ID), anyLong())).thenReturn(UNIVERSE_SOURCE_ID);
        when(universeService.dbConnectionForBinding(UNIVERSE_SOURCE_ID))
                .thenReturn(Optional.of(DbSource.builder().id(CONNECTION_ID).build()));

        doAnswer(call -> record("checkWritable")).when(versionWriteGuard).checkWritable(VERSION_ID);
        doAnswer(call -> record("rejectIfNotWritable")).when(versionWriteGuard).rejectIfNotWritable(VERSION_ID);
        when(informationSchemaService.getTables(eq(CONNECTION_ID), any())).thenAnswer(call -> {
            record("tables");
            return List.of();
        });
        when(informationSchemaService.getColumns(eq(CONNECTION_ID), anyString(), any())).thenAnswer(call -> {
            record("columns");
            return List.of(DbColumnMetadataDto.builder().columnName("id").dataType("VARCHAR").build());
        });
    }

    @Test
    void importFromDbReadsTheCatalogBeforeItOpensTheWritingTransaction() {
        when(physicalTables.find(VERSION_ID, UNIVERSE_SOURCE_ID, null, null, "orders")).thenReturn(Optional.empty());
        when(tableRepository.saveAndFlush(any())).thenAnswer(call -> {
            record("saveTable");
            return call.getArgument(0);
        });

        dbImport.importFromDb(VERSION_ID, new SlImportRequest(CONNECTION_ID, List.of("orders"), null, null));

        assertThat(seen).as("판정·카탈로그 조회는 트랜잭션 밖, 쓴 사람 기록과 쓰기는 그 뒤의 트랜잭션 안")
                .containsExactly("checkWritable:false", "tables:false", "columns:false",
                        "rejectIfNotWritable:true", "saveTable:true");
    }

    @Test
    void previewImportReadsTheCatalogBeforeItOpensTheReadingTransaction() {
        when(physicalTables.find(VERSION_ID, UNIVERSE_SOURCE_ID, null, null, "orders")).thenAnswer(call -> {
            record("findTable");
            return Optional.empty();
        });

        dbImport.previewImport(VERSION_ID, new SlImportRequest(CONNECTION_ID, List.of("orders"), null, null));

        assertThat(seen).containsExactly("tables:false", "columns:false", "findTable:true");
    }

    @Test
    void jsonImportReadsTheDbColumnsBeforeItOpensTheWritingTransaction() {
        SemanticTable orders = createTable(TABLE_ID, VERSION_ID, "orders", "orders");
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(orders));
        when(tableRepository.findByVersionIdAndName(VERSION_ID, "orders")).thenAnswer(call -> {
            record("findTable");
            return Optional.of(orders);
        });
        when(sourceResolver.resolve(eq(UNIVERSE_ID), any(), any()))
                .thenReturn(new SlPayloadSourceResolver.Resolution(Map.of(), List.of(), false));

        jsonImport.mergeImport(VERSION_ID, Map.of("tables", List.of(Map.of(
                "name", "orders", "tableName", "orders",
                "columns", List.of(Map.of("column", "id", "name", "id"))))), ExportScope.SL);

        assertThat(seen).as("대상 DB 컬럼 조회는 트랜잭션 밖, 쓴 사람 기록과 semantic table 대조는 그 뒤의 트랜잭션 안")
                .containsExactly("checkWritable:false", "columns:false",
                        "rejectIfNotWritable:true", "findTable:true");
    }

    private Object record(String what) {
        seen.add(what + ":" + open.get());
        return null;
    }
}
