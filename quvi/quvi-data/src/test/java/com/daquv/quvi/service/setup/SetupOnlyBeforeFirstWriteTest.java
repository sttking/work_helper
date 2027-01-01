package com.daquv.quvi.service.setup;

import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.VersionSettingService;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.universe.UniverseConfigService;
import com.daquv.quvi.service.universe.UniverseCrudService;
import com.daquv.quvi.service.universe.UniverseService;

import com.daquv.quvi.dto.setup.DataSourceSetupRequest;
import com.daquv.quvi.config.bootstrap.SeedLoader;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.fixture.LayerVersionFixtures;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.branch.SlBranchService;
import com.daquv.quvi.service.sl.io.SlImportService;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sql.ConnectionTester;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-10-14, 운영 중인 Universe 에 배정된 customer 가 설치 표면
 *          ({@code /setup/tables})을 불러 승인 없이 main 에 Model 을 넣을 수 있었다. 설치 흐름은 Editor 판정과 승인을 건너뛰고 바로 병합하는데, 그 문을 "배정이 있다"
 *          하나로만 열었기 때문이다.
 *
 *          잠그는 주장: <b>설치 흐름이 main 을 바꾸는 것은 그 칸이 아직 비어 있을 때뿐이다.</b> 테이블은
 *          main 에 Model 이 하나도 없을 때, 표준 context 복구는 main 에 표준 context 가 빠져 있을 때만 들어가고,
 *          그 밖에는 Branch 도 병합도 복구도 일어나지 않은 채 거절된다.
 *
 * Rule: AR-C4, SV-I13
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SetupOnlyBeforeFirstWriteTest {

    private static final String USER = "first-user";
    private static final Long UNIVERSE_ID = 41L;
    private static final Long MAIN_VERSION_ID = 900L;
    private static final Long BRANCH_VERSION_ID = 901L;

    @Mock private SettingService settingService;
    @Mock private UniverseService universeService;
    @Mock private UniverseCrudService universeCrudService;
    @Mock private UniverseConfigService universeConfigService;
    @Mock private DbSourceService dbConnectionService;
    @Mock private ConnectionTester connectionTester;
    @Mock private SlVersionService slVersionService;
    @Mock private SlImportService slImportService;
    @Mock private SlBranchService slBranchService;
    @Mock private SlMergeService slMergeService;
    @Mock private SlVersionQueryService slVersionQueryService;
    @Mock private SemanticLayerService semanticLayerService;
    @Mock private InformationSchemaService informationSchemaService;
    @Mock private VersionSettingService versionSettingService;
    @Mock private SeedLoader seedLoader;
    @Mock private AgentCustomContextService agentCustomContextService;
    @Spy private TransactionTemplate transaction = new TransactionTemplate(mock(PlatformTransactionManager.class));

    @InjectMocks private SetupService setupService;

    private void assignedUniverse(List<SemanticTable> tablesOnMain, Integer tableTopKOnMain) {
        when(settingService.assignedUniverseIdOf(USER)).thenReturn(UNIVERSE_ID);
        when(settingService.loadSetting(USER)).thenReturn(Setting.builder().userId(USER).build());
        when(universeService.defaultDbConnectionForUniverse(UNIVERSE_ID))
                .thenReturn(Optional.of(DbSource.builder()
                        .id(3L).dbType(DbType.POSTGRESQL).host("db.local").port(5432)
                        .schemaName("public").databaseName("sales").build()));
        when(slVersionService.getMainVersionForUniverse(UNIVERSE_ID))
                .thenReturn(LayerVersionFixtures.withId(MAIN_VERSION_ID, LayerVersion.MAIN_BRANCH_NAME));
        when(slVersionQueryService.listVersions(UNIVERSE_ID)).thenReturn(List.of());
        when(slBranchService.createBranchForUniverse(anyLong(), anyString(), anyString(), anyString(), any()))
                .thenReturn(LayerVersionFixtures.withId(BRANCH_VERSION_ID, "setup"));
        when(semanticLayerService.getSemanticTables(MAIN_VERSION_ID)).thenReturn(tablesOnMain);
        doAnswer(call -> {
            Setting target = call.getArgument(0);
            target.setTableTopK(tableTopKOnMain);
            return null;
        }).when(versionSettingService).overlay(any(Setting.class), eq(MAIN_VERSION_ID));
    }

    @Test
    void tablesGoInWhileMainHasNoTable() {
        assignedUniverse(List.of(), null);

        setupService.importTables(USER, List.of("orders"), null, null);

        verify(slMergeService).merge(USER, BRANCH_VERSION_ID);
    }

    @Test
    void tablesAreRefusedOnceMainHasATable() {
        assignedUniverse(List.of(SemanticTable.builder().name("orders").tableName("orders").build()), null);

        assertThatThrownBy(() -> setupService.importTables(USER, List.of("customers"), null, null))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        verify(slBranchService, never()).createBranchForUniverse(anyLong(), anyString(), anyString(), anyString(), any());
        verify(slMergeService, never()).merge(anyString(), any());
    }

    @Test
    void dataSourceTestIsRefusedForSomeoneStandingInAnUniverseTheyDidNotSetUp() {
        when(settingService.assignedUniverseIdOf(USER)).thenReturn(null);
        when(settingService.universeIdOf(USER)).thenReturn(UNIVERSE_ID);

        assertThatThrownBy(() -> setupService.testDataSource(USER, new DataSourceSetupRequest(
                "u", DbType.POSTGRESQL, "elsewhere", 5432, "sales", "public", null, "u", "")))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        verify(connectionTester, never()).test(any(DbSource.class), any(), any());
    }

    @Test
    void contextIsRepairedWhileMainLacksStandardContext() {
        assignedUniverse(List.of(), null);
        when(seedLoader.countMissingForUniverse(UNIVERSE_ID)).thenReturn(2);

        setupService.repairContext(USER);

        verify(seedLoader).repairUniverse(UNIVERSE_ID);
    }

    @Test
    void contextRepairIsRefusedOnceMainHasItAll() {
        assignedUniverse(List.of(SemanticTable.builder().name("orders").tableName("orders").build()), 50);
        when(seedLoader.countMissingForUniverse(UNIVERSE_ID)).thenReturn(0);

        assertThatThrownBy(() -> setupService.repairContext(USER))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        verify(seedLoader, never()).repairUniverse(any());
        verify(seedLoader, never()).seedUniverse(any());
    }
}
