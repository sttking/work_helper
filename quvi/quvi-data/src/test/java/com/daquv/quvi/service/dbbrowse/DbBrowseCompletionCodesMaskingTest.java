package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.dbbrowse.CompletionCodesDto;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.CodeValue;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.CodeAutoValueRepository;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.sl.ColumnDescriptionHelper;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.codemapping.CodeCollectionLog;
import com.daquv.quvi.service.sl.codemapping.CodeMappingCollectionService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingStatusService;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.ExecutionUniverseResolver;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — SQL 편집기 자동완성이 내주는 Code Mapping 의 수집 값은 보는 사람의 역할 기본 판정으로 가려 나간다:
 * 수집 쿼리가 Masking 이 걸린 컬럼을 별칭만 바꿔 읽었으면 그 라인리지로 되짚어 가리고, 직접 입력 값은 그대로 둔다. 가릴
 * mapping 을 찾지 못하면 원본 대신 목록을 거둔다.
 *
 * Rule: DM-O9
 */
@ExtendWith(MockitoExtension.class)
class DbBrowseCompletionCodesMaskingTest {

    private static final String VIEWER = "viewer";
    private static final long SOURCE_ID = 1L;
    private static final long UNIVERSE_ID = 5L;
    private static final long VERSION_ID = 7L;
    private static final long MAPPING_ID = 3L;
    private static final String QUERY = "SELECT c.cust_nm AS name, c.cust_cd AS code_value FROM customer c";
    private static final DbSource CONNECTION = DbSource.builder().id(10L).dbType(DbType.POSTGRESQL).build();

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
    @Mock private AccessShaper shaper;

    @InjectMocks
    private CodeMappingCollectionService collectionService;

    private final CodeMappingService codeMappingService = mock(CodeMappingService.class);
    private final CodeMapping customer = CodeMapping.builder().id(MAPPING_ID).universeId(UNIVERSE_ID)
            .versionId(VERSION_ID).columnHint("CUST_CD").collectionQuery(QUERY).collectionOperatorUserId("operator")
            .build();
    private DbBrowseCompletionService completion;

    @BeforeEach
    void anEditorOnAVersionWithACollectedAndAManualValue() {
        UserFixtures.setAuthentication(UserFixtures.createUser(VIEWER), QuviRole.expand(Set.of(QuviRole.SL_MAINTAINER)));
        DbSourceService dbSourceService = mock(DbSourceService.class);
        ExecutionUniverseResolver universeResolver = mock(ExecutionUniverseResolver.class);
        SlVersionService slVersionService = mock(SlVersionService.class);
        LayerVersion main = mock(LayerVersion.class);
        when(dbSourceService.dbSourceForTurn(VIEWER, SOURCE_ID)).thenReturn(Optional.of(CONNECTION));
        when(universeResolver.resolve(CONNECTION.getId(), VIEWER)).thenReturn(UNIVERSE_ID);
        when(slVersionService.findMainVersionForUniverse(UNIVERSE_ID)).thenReturn(Optional.of(main));
        when(main.getVersionId()).thenReturn(VERSION_ID);
        when(codeMappingService.loadCodeMappingsByVersion(VERSION_ID)).thenReturn(Map.of(
                "CUST_CD", Map.of("직접 입력", List.of("M01"), "홍길동", List.of("C001"))));
        completion = new DbBrowseCompletionService(mock(DbBrowseService.class), dbSourceService, universeResolver,
                slVersionService, mock(SemanticLayerService.class), mock(SemanticColumnRepository.class),
                mock(ColumnDescriptionHelper.class), codeMappingService, collectionService);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static Map<String, String> byCode(CompletionCodesDto dto) {
        return dto.codes().stream().collect(Collectors.toMap(c -> c.values().get(0),
                CompletionCodesDto.Code::name));
    }

    @Test
    void theCollectedNameGoesOutMasked_andTheManualOneAsWritten() {
        when(codeMappingService.findMapping(VERSION_ID, "CUST_CD")).thenReturn(Optional.of(customer));
        when(codeValueRepository.findByCodeMappingIdAndNameIn(eq(MAPPING_ID), any())).thenReturn(List.of(
                CodeValue.builder().codeMappingId(MAPPING_ID).name("직접 입력").codeValue("M01").build()));
        when(sourcePlanner.plan(QUERY, "operator", UNIVERSE_ID, VERSION_ID))
                .thenReturn(new StatementSourcePlanner.Single(CONNECTION));
        when(accessShapingService.shaperForConnection(CONNECTION, VIEWER)).thenReturn(Optional.of(shaper));
        when(shaper.userCatalog()).thenReturn(new SensitiveMasker.Catalog(
                Map.of("cust_nm", MaskFormat.FULL), Set.of("cust_nm", "cust_cd")));

        CompletionCodesDto dto = completion.codes(VIEWER, SOURCE_ID, "cust_cd", null);

        assertThat(byCode(dto)).containsExactlyInAnyOrderEntriesOf(Map.of("C001", "***", "M01", "직접 입력"));
    }

    @Test
    void aMappingThatCannotBeFoundWithholdsTheList() {
        when(codeMappingService.findMapping(VERSION_ID, "CUST_CD")).thenReturn(Optional.empty());

        assertThat(completion.codes(VIEWER, SOURCE_ID, "CUST_CD", null).codes()).isEmpty();
    }
}
