package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.codemapping.CollectionPreviewDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.CodeAutoValueRepository;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.DesignatedOperator;
import com.daquv.quvi.service.sql.ExecutableSqlFixtures;
import com.daquv.quvi.service.sql.PhysicalSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.mask.AdminScreenGroup;
import com.daquv.quvi.service.sql.mask.MaskingExceptionsForTest;
import com.daquv.quvi.service.sql.mask.MaskingView;
import com.daquv.quvi.service.sql.mask.MaskingViewer;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Code Mapping collection preview 는 사람에게 가는 출구라 보는 사람의 판정으로 가린다. 수집 쿼리가
 * Masking 이 걸린 컬럼을 {@code name}·{@code code_value} 로 별칭만 바꿔 읽어도 라인리지로 되짚어 가리고, 같은 문장의 평문
 * 컬럼은 가리지 않는다. 판정은 Code Mapping collection 묶음의 Masking Exception 을 거친다 — 원본 예외면 원본이다.
 * operator tool 로 돌면 결과가 대화에 남으므로 원본 예외도 역할의 기본 판정으로 가린다.
 * Masking 설정을 읽지 못하면 행을 내보내지 않는다.
 *
 * Rule: DM-O13
 */
@Isolated("Masking Exception 의 정적 연결을 바꾼다")
@ExtendWith(MockitoExtension.class)
class CodeMappingCollectionPreviewMaskingTest {

    private static final String MAINTAINER = "maintainer";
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
    @Mock private AccessShaper shaper;

    @InjectMocks
    private CodeMappingCollectionService service;

    @BeforeEach
    void runsTheQuery() {
        UserFixtures.setAuthentication(UserFixtures.createUser(MAINTAINER), QuviRole.expand(Set.of(QuviRole.SL_MAINTAINER)));
        when(sourcePlanner.plan(anyString(), any(), any(), any())).thenReturn(new StatementSourcePlanner.Single(CONNECTION));
        when(physicalSqlGateway.unshaped(anyString(), any(), anyString(), anyString()))
                .thenAnswer(inv -> ExecutableSqlFixtures.of(inv.getArgument(0)));
        when(sqlExecutor.execute(any(), any(DbSource.class), any(), any(), any())).thenReturn(new SqlResult(
                List.of(new ColumnHeader("name", ColumnType.VARCHAR), new ColumnHeader("code_value", ColumnType.VARCHAR)),
                List.<Object[]>of(new Object[]{"홍길동", "C001"})));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private void custNmMaskedForUsers() {
        when(accessShapingService.shaperForConnection(CONNECTION, MAINTAINER)).thenReturn(Optional.of(shaper));
        when(shaper.userCatalog()).thenReturn(new SensitiveMasker.Catalog(
                Map.of("cust_nm", MaskFormat.FULL), Set.of("cust_nm", "cust_cd")));
    }

    @Test
    void aMaintainerWithNoExceptionSeesAnAliasedMaskedColumnMasked_andThePlainOneAsIs() {
        custNmMaskedForUsers();

        CollectionPreviewDto preview = service.preview(5L, null, QUERY, MAINTAINER);

        assertThat(preview.getRows()).hasSize(1);
        assertThat(preview.getRows().get(0)).containsExactly("***", "C001");
    }

    @Test
    void aMaskExceptionOnTheCollectionGroupMasks_anOriginalExceptionShowsTheOriginal() throws Exception {
        custNmMaskedForUsers();
        try (AutoCloseable ignored = MaskingExceptionsForTest.use((group, userId, roles) ->
                group == AdminScreenGroup.CODE_MAPPING_COLLECTION ? MaskingView.ORIGINAL : MaskingView.CUSTOMER)) {
            assertThat(service.preview(5L, null, QUERY, MAINTAINER).getRows().get(0)).containsExactly("홍길동", "C001");
        }
        try (AutoCloseable ignored = MaskingExceptionsForTest.use((group, userId, roles) -> MaskingView.CUSTOMER)) {
            assertThat(service.preview(5L, null, QUERY, MAINTAINER).getRows().get(0)).containsExactly("***", "C001");
        }
    }

    @Test
    void anOriginalExceptionStillMasksForAnOperatorTool_whoseResultStaysInTheConversation() throws Exception {
        custNmMaskedForUsers();
        try (AutoCloseable ignored = MaskingExceptionsForTest.use((group, userId, roles) -> MaskingView.ORIGINAL)) {
            CollectionPreviewDto preview = MaskingViewer.within(new MaskingViewer.Scope(AdminScreenGroup.CONSOLE, true),
                    () -> service.preview(5L, null, QUERY, MAINTAINER));

            assertThat(preview.getRows().get(0)).containsExactly("***", "C001");
        }
    }

    @Test
    void unreadableMaskingSettingsWithholdTheRows() {
        when(accessShapingService.shaperForConnection(CONNECTION, MAINTAINER))
                .thenThrow(new IllegalStateException("manifest"));

        assertThatThrownBy(() -> service.preview(5L, null, QUERY, MAINTAINER))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Masking");
    }
}
