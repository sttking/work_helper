package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.codemapping.CodeMappingSearchResultDto;
import com.daquv.quvi.dto.codemapping.CodeValueDto;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.CodeAutoValueRepository;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.mask.AdminScreenGroup;
import com.daquv.quvi.service.sql.mask.MaskingExceptionsForTest;
import com.daquv.quvi.service.sql.mask.MaskingView;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Code Mapping 값 화면과 검색 시험의 수집 값은 Console 묶음의 출구라 보는 사람의 판정으로 가린다. 수집은 원본을
 * 담으므로, 수집 쿼리가 Masking 이 걸린 컬럼을 {@code name}·{@code code_value} 로 별칭만 바꿔 읽었으면 그 라인리지로 되짚어
 * 가리고 평문 컬럼은 그대로 둔다. 판정은 Console 묶음의 Masking Exception 을 거친다 — 원본 예외면 원본, 가림 예외면 가린다.
 * 직접 입력 값은 SQL 결과가 아니라 가리지 않는다. 수집 쿼리의 소스를 정하지 못하면 수집 값을 통째로 가린다. 검색 시험의 hit 는 코드값이 여럿이면 목록이라
 * 그 모양을 지킨 채 가린다.
 *
 * Rule: DM-O13
 */
@Isolated("Masking Exception 의 정적 연결을 바꾼다")
@ExtendWith(MockitoExtension.class)
class CodeMappingValuesTakeConsoleMaskingTest {

    private static final String MAINTAINER = "maintainer";
    private static final long MAPPING_ID = 3L;
    private static final String QUERY = "SELECT c.cust_nm AS name, c.cust_cd AS code_value FROM customer c";
    private static final DbSource CONNECTION =
            DbSource.builder().id(10L).dbType(DbType.POSTGRESQL).build();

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
    private CodeMappingCollectionService service;

    @BeforeEach
    void aCollectedMapping() {
        UserFixtures.setAuthentication(UserFixtures.createUser(MAINTAINER), QuviRole.expand(Set.of(QuviRole.SL_MAINTAINER)));
        when(codeMappingRepository.findById(MAPPING_ID)).thenReturn(Optional.of(CodeMapping.builder()
                .id(MAPPING_ID).universeId(5L).versionId(7L).collectionQuery(QUERY)
                .collectionOperatorUserId("operator").build()));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private void custNmMaskedForUsers() {
        when(sourcePlanner.plan(QUERY, "operator", 5L, 7L)).thenReturn(new StatementSourcePlanner.Single(CONNECTION));
        when(accessShapingService.shaperForConnection(CONNECTION, MAINTAINER)).thenReturn(Optional.of(shaper));
        when(shaper.userCatalog()).thenReturn(new SensitiveMasker.Catalog(
                Map.of("cust_nm", MaskFormat.FULL), Set.of("cust_nm", "cust_cd")));
    }

    private static List<CodeValueDto> values() {
        return List.of(
                CodeValueDto.builder().name("직접 입력").codeValue("M01").source(CodeAutoValueStore.MANUAL).build(),
                CodeValueDto.builder().name("홍길동").codeValue("C001").source(CodeAutoValueStore.AUTO).build());
    }

    private static List<List<String>> shown(List<CodeValueDto> values) {
        return values.stream().map(v -> List.of(v.getName(), v.getCodeValue())).toList();
    }

    @Test
    void withNoExceptionACollectedValueReadFromAMaskedColumnIsMasked_andTheManualOneIsNot() {
        custNmMaskedForUsers();

        assertThat(shown(service.valuesForViewer(MAPPING_ID, values(), MAINTAINER)))
                .containsExactly(List.of("직접 입력", "M01"), List.of("***", "C001"));
    }

    @Test
    void theConsoleGroupsExceptionDecides_notTheCollectionGroups() throws Exception {
        try (AutoCloseable ignored = MaskingExceptionsForTest.use((group, userId, roles) ->
                group == AdminScreenGroup.CONSOLE ? MaskingView.ORIGINAL : MaskingView.CUSTOMER)) {
            assertThat(shown(service.valuesForViewer(MAPPING_ID, values(), MAINTAINER)))
                    .containsExactly(List.of("직접 입력", "M01"), List.of("홍길동", "C001"));
        }
        custNmMaskedForUsers();
        try (AutoCloseable ignored = MaskingExceptionsForTest.use((group, userId, roles) ->
                group == AdminScreenGroup.CODE_MAPPING_COLLECTION ? MaskingView.ORIGINAL : MaskingView.CUSTOMER)) {
            assertThat(shown(service.valuesForViewer(MAPPING_ID, values(), MAINTAINER)))
                    .containsExactly(List.of("직접 입력", "M01"), List.of("***", "C001"));
        }
    }

    @Test
    void aCollectionQueryWhoseSourceCannotBeFoundMasksEveryCollectedValue() {
        when(sourcePlanner.plan(anyString(), any(), any(), any()))
                .thenThrow(new IllegalArgumentException("읽는 테이블이 없다"));

        assertThat(shown(service.valuesForViewer(MAPPING_ID, values(), MAINTAINER)))
                .containsExactly(List.of("직접 입력", "M01"), List.of("***", "***"));
    }

    private static List<CodeMappingSearchResultDto> hits() {
        return List.of(
                CodeMappingSearchResultDto.builder().rank(1).name("홍길동").codeValue("C001").score(0.9).build(),
                CodeMappingSearchResultDto.builder().rank(2).name("김철수").codeValue(List.of("C002", "C003"))
                        .score(0.8).build());
    }

    @Test
    void aSearchTestHitReadFromAMaskedColumnIsMasked_keepingTheShapeOfItsCodeValue() throws Exception {
        try (AutoCloseable ignored = MaskingExceptionsForTest.use((group, userId, roles) ->
                group == AdminScreenGroup.CONSOLE ? MaskingView.ORIGINAL : MaskingView.CUSTOMER)) {
            assertThat(service.searchResultsForViewer(MAPPING_ID, hits(), MAINTAINER))
                    .extracting(CodeMappingSearchResultDto::getName).containsExactly("홍길동", "김철수");
        }
        custNmMaskedForUsers();

        List<CodeMappingSearchResultDto> shown = service.searchResultsForViewer(MAPPING_ID, hits(), MAINTAINER);

        assertThat(shown).extracting(CodeMappingSearchResultDto::getName).containsExactly("***", "***");
        assertThat(shown).extracting(CodeMappingSearchResultDto::getCodeValue)
                .containsExactly("C001", List.of("C002", "C003"));
        assertThat(shown).extracting(CodeMappingSearchResultDto::getRank).containsExactly(1, 2);
    }

    @Test
    void aSearchTestWhoseCollectionSourceCannotBeFoundMasksEveryCollectedValue() {
        when(sourcePlanner.plan(anyString(), any(), any(), any()))
                .thenThrow(new IllegalArgumentException("읽는 테이블이 없다"));

        List<CodeMappingSearchResultDto> shown = service.searchResultsForViewer(MAPPING_ID, hits(), MAINTAINER);

        assertThat(shown).extracting(CodeMappingSearchResultDto::getName).containsExactly("***", "***");
        assertThat(shown).extracting(CodeMappingSearchResultDto::getCodeValue)
                .containsExactly("***", List.of("***", "***"));
    }
}
