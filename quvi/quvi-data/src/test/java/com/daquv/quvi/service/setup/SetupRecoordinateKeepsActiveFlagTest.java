package com.daquv.quvi.service.setup;

import com.daquv.quvi.config.bootstrap.SeedLoader;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.setup.DataSourceSetupRequest;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.branch.SlBranchService;
import com.daquv.quvi.service.sl.io.SlImportService;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.manifest.ActiveMainManifestCache;
import com.daquv.quvi.service.sql.BigQueryService;
import com.daquv.quvi.service.sql.SalesforceService;
import com.daquv.quvi.service.sql.ConnectionTester;
import com.daquv.quvi.service.sql.ExecuteAsSettingService;
import com.daquv.quvi.service.sql.WriteSettingService;
import com.daquv.quvi.service.sql.JdbcTemplateResolver;
import com.daquv.quvi.service.universe.UniverseConfigService;
import com.daquv.quvi.service.universe.UniverseCrudService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.queryguard.execute.QueryGuardExecuteDataSourceFactory;
import org.junit.jupiter.api.AfterEach;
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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 설치 흐름의 좌표 수정은 접속 정보만 싣는 DB Source 편집이라, 운영자가 비활성으로 돌린 DB Source 를
 * 다시 활성으로 뒤집지 않고 위임으로 옮긴 연결 방식도 직접 연결로 되돌리지 않는다. 활성 여부와 연결 방식의 기본값은 등록에만 있다.
 * Rule: DB-C2
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@SuppressWarnings("unchecked")
class SetupRecoordinateKeepsActiveFlagTest {

    private static final String USER = "wonho";
    private static final Long UNIVERSE_ID = 802L;
    private static final Long CONNECTION_ID = 1567L;

    private final DbSourceRepository repository = mock(DbSourceRepository.class);

    @Mock private SettingService settingService;
    @Mock private UniverseService universeService;
    @Mock private UniverseCrudService universeCrudService;
    @Mock private UniverseConfigService universeConfigService;
    @Spy private DbSourceService dbConnectionService = new DbSourceService(repository,
            mock(CheckpointVersionService.class), mock(SettingService.class), mock(BigQueryService.class),
            mock(SalesforceService.class), mock(UniverseService.class), mock(JdbcTemplateResolver.class),
            (ObjectProvider<QueryGuardExecuteDataSourceFactory>) mock(ObjectProvider.class),
            new ActiveMainManifestCache(), mock(ExecuteAsSettingService.class),
                mock(WriteSettingService.class));
    @Mock private ConnectionTester connectionTester;
    @Mock private SlVersionService slVersionService;
    @Mock private SlImportService slImportService;
    @Mock private SlBranchService slBranchService;
    @Mock private SlMergeService slMergeService;
    @Mock private SlVersionQueryService slVersionQueryService;
    @Mock private SemanticLayerService semanticLayerService;
    @Mock private InformationSchemaService informationSchemaService;
    @Mock private SeedLoader seedLoader;
    @Mock private AgentCustomContextService agentCustomContextService;

    @InjectMocks private SetupService setupService;

    private static final DataSourceSetupRequest CORRECTED = new DataSourceSetupRequest(
            "영업 데이터", DbType.POSTGRESQL, "10.0.0.11", 5432,
            "analytics", "public", null, "quvi", "고친-비밀번호");

    @BeforeEach
    void signInAsUniverseAdmin() {
        QuviUserDetails details = new QuviUserDetails(User.builder().userId(USER).build(),
                EnumSet.of(QuviRole.UNIVERSE_ADMIN));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private DbSource standing(String status, ConnectionType connectionType) {
        DbSource stored = DbSource.builder()
                .id(CONNECTION_ID).dbType(DbType.POSTGRESQL).connectionType(connectionType)
                .host("10.0.0.1").port(5432).schemaName("public").databaseName("analytics")
                .dbUserId("quvi").dbUserPw("옛-비밀번호").status(status).build();
        when(settingService.assignedUniverseIdOf(USER)).thenReturn(UNIVERSE_ID);
        when(settingService.universeIdOf(USER)).thenReturn(UNIVERSE_ID);
        when(universeService.defaultDbConnectionForUniverse(UNIVERSE_ID)).thenReturn(Optional.of(stored));
        when(universeService.universeIdsForDbConnection(CONNECTION_ID)).thenReturn(List.of(UNIVERSE_ID));
        when(slVersionService.getMainVersionForUniverse(UNIVERSE_ID))
                .thenReturn(LayerVersion.builder().branchName("main").build());
        when(semanticLayerService.getSemanticTables(any())).thenReturn(List.of());
        when(settingService.loadSetting(USER)).thenReturn(Setting.builder().userId(USER).build());
        when(repository.findById(CONNECTION_ID)).thenReturn(Optional.of(stored));
        when(repository.save(any(DbSource.class))).thenAnswer(inv -> inv.getArgument(0));
        return stored;
    }

    @Test
    void recoordinatingAnInactiveSourceLeavesItInactive() {
        DbSource stored = standing(DbSource.STATUS_DEACTIVE, ConnectionType.JDBC);

        setupService.connectDataSource(USER, CORRECTED);

        assertThat(stored.getHost()).isEqualTo("10.0.0.11");
        assertThat(stored.getStatus()).isEqualTo(DbSource.STATUS_DEACTIVE);
    }

    @Test
    void recoordinatingADelegatedSourceKeepsItsTransport() {
        DbSource stored = standing(DbSource.STATUS_ACTIVE, ConnectionType.PROXY);

        setupService.connectDataSource(USER, CORRECTED);

        assertThat(stored.getHost()).isEqualTo("10.0.0.11");
        assertThat(stored.getConnectionType()).isEqualTo(ConnectionType.PROXY);
    }
}
