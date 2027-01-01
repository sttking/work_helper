package com.daquv.quvi.service.setup;

import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.universe.UniverseConfigService;
import com.daquv.quvi.service.universe.UniverseCrudService;
import com.daquv.quvi.service.universe.UniverseService;

import com.daquv.quvi.config.bootstrap.SeedLoader;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.dbsource.DbSourceResponseDto;
import com.daquv.quvi.dto.setup.DataSourceSetupRequest;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.fixture.LayerVersionFixtures;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.branch.SlBranchService;
import com.daquv.quvi.service.sl.io.SlImportService;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sql.ConnectionTester;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 역할 없는 사람은 설치 흐름에서 좌표가 이미 선 범위의 DB Source 를 고치지 못한다.
 *          저장도 연결 테스트도 거절되고, 접속 정보와 범위 이름은 그대로 남는다. Universe Admin·System
 *          Admin 은 같은 자리에서 고친다. 좌표가 빈 자리를 채우는 것은 첫 조립이라 역할 없이도 되지만, 그때도
 *          범위 이름은 바뀌지 않는다.
 *
 * Rule: AR-C4
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SetupRecoordinateNeedsRoleTest {

    private static final String USER = "customer-c";
    private static final Long UNIVERSE_ID = 802L;
    private static final Long MAIN_VERSION_ID = 1542L;
    private static final Long CONNECTION_ID = 1567L;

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
    @Mock private SeedLoader seedLoader;
    @Mock private AgentCustomContextService agentCustomContextService;

    @InjectMocks private SetupService setupService;

    private static final DataSourceSetupRequest ELSEWHERE = new DataSourceSetupRequest(
            "다른 이름", DbType.POSTGRESQL, "evil.example", 5432,
            "analytics", "public", null, "x", "y");

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void noRoleCallerCannotRecoordinateAnAssembledUniverse() {
        signIn(EnumSet.noneOf(QuviRole.class));
        assignedTo("10.0.0.1");

        assertThatThrownBy(() -> setupService.connectDataSource(USER, ELSEWHERE))
                .isInstanceOf(BusinessException.class);

        verify(dbConnectionService, never()).updateConnection(anyString(), anyLong(), any());
        verify(universeCrudService, never()).rename(anyLong(), anyString());
    }

    /** 테스트는 저장된 비밀번호를 실어 요청이 고른 곳으로 접속한다 — 저장만 막으면 비밀번호가 밖으로 나간다. */
    @Test
    void noRoleCallerCannotTestNewCoordinatesForAnAssembledUniverse() {
        signIn(EnumSet.noneOf(QuviRole.class));
        assignedTo("10.0.0.1");

        assertThatThrownBy(() -> setupService.testDataSource(USER, ELSEWHERE))
                .isInstanceOf(BusinessException.class);

        verify(connectionTester, never()).test(any(DbSource.class), any(), anyString());
    }

    /** 역할은 있어도 Universe Admin·System Admin 이 아니면 역할 없는 사람과 같다. */
    @Test
    void editorWithoutAdminRoleCannotRecoordinateEither() {
        signIn(EnumSet.of(QuviRole.SL_EDITOR));
        assignedTo("10.0.0.1");

        assertThatThrownBy(() -> setupService.connectDataSource(USER, ELSEWHERE))
                .isInstanceOf(BusinessException.class);

        verify(dbConnectionService, never()).updateConnection(anyString(), anyLong(), any());
    }

    @ParameterizedTest
    @EnumSource(value = QuviRole.class, names = {"UNIVERSE_ADMIN", "SYSTEM_ADMIN"})
    void adminRecoordinatesTheSameConnection(QuviRole role) {
        signIn(EnumSet.of(role));
        assignedTo("10.0.0.1");

        setupService.connectDataSource(USER, ELSEWHERE);

        verify(dbConnectionService).updateConnection(eq(USER), eq(CONNECTION_ID), any());
        verify(universeCrudService).rename(UNIVERSE_ID, "다른 이름");
    }

    /** 이름과 DB 종류만으로 세운 자리의 좌표를 처음 채우는 것은 첫 조립의 끝이다. */
    @Test
    void noRoleCallerStillFillsTheFirstCoordinate() {
        signIn(EnumSet.noneOf(QuviRole.class));
        assignedTo(null);

        setupService.connectDataSource(USER, ELSEWHERE);

        verify(dbConnectionService).updateConnection(eq(USER), eq(CONNECTION_ID), any());
    }

    /**
     * 화면은 좌표와 함께 이름을 늘 싣는다. 이름 고치기는 Universe Admin·System Admin 의 일이라, 같은 이름을 실은 요청이
     * 이름 고치기로 가면 역할 없는 사람의 첫 좌표 저장까지 거절된다.
     */
    @Test
    void noRoleCallerFillingTheFirstCoordinateWithTheSameNameDoesNotRename() {
        signIn(EnumSet.noneOf(QuviRole.class));
        assignedTo(null);
        when(universeService.nameOf(UNIVERSE_ID)).thenReturn("다른 이름");

        setupService.connectDataSource(USER, ELSEWHERE);

        verify(dbConnectionService).updateConnection(eq(USER), eq(CONNECTION_ID), any());
        verify(universeCrudService, never()).rename(anyLong(), anyString());
    }

    private void assignedTo(String host) {
        when(settingService.assignedUniverseIdOf(USER)).thenReturn(UNIVERSE_ID);
        when(settingService.universeIdOf(USER)).thenReturn(UNIVERSE_ID);
        when(universeService.defaultDbConnectionForUniverse(UNIVERSE_ID))
                .thenReturn(Optional.of(DbSource.builder()
                        .id(CONNECTION_ID).dbType(DbType.POSTGRESQL)
                        .host(host).port(5432)
                        .schemaName("public").databaseName("analytics").build()));
        when(universeService.universeIdsForDbConnection(CONNECTION_ID)).thenReturn(List.of(UNIVERSE_ID));
        when(slVersionService.getMainVersionForUniverse(UNIVERSE_ID))
                .thenReturn(LayerVersionFixtures.withId(MAIN_VERSION_ID, "main"));
        when(semanticLayerService.getSemanticTables(any())).thenReturn(List.of());
        when(settingService.loadSetting(USER)).thenReturn(Setting.builder().userId(USER).build());
        when(seedLoader.countMissingForUniverse(UNIVERSE_ID)).thenReturn(0);
        when(dbConnectionService.updateConnection(anyString(), anyLong(), any()))
                .thenReturn(DbSourceResponseDto.builder().id(CONNECTION_ID).build());
    }

    private static void signIn(Set<QuviRole> roles) {
        QuviUserDetails details = new QuviUserDetails(User.builder().userId(USER).build(), roles);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }
}
