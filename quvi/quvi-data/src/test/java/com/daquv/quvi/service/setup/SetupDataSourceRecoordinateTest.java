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
import com.daquv.quvi.dto.setup.SetupStateDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.fixture.LayerVersionFixtures;
import com.daquv.quvi.entity.SemanticTable;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-09-08, 설치 흐름에서 접속 정보를 틀리게 넣은 사람이 테이블 칸에 갇혔다.
 *          목록 조회가 실패해도 되돌아갈 길이 없었고, 되돌아가더라도 두 번째 저장이 "이미 Universe 에
 *          서 있습니다" 로 거절됐다.
 *
 *          잠그는 주장: <b>테이블을 아직 하나도 안 들여온 사람의 DB Source 저장은 좌표 수정이다</b>
 *          — 같은 DbSource 를 고쳐 쓰고, 새 소스도 새 범위도 만들지 않는다. 새로 만들면 범위에
 *          소스가 둘이 되고 그중 어느 것이 지금 좌표인지 화면도 질의도 못 고른다.
 *
 *          함께: 모델이 하나라도 들어온 뒤에는 거절한다(그 정의들이 옛 좌표로 읽은 것이므로), 그리고
 *          배포 기본 범위에 선 사람은 여전히 아무것도 못 만든다.
 *
 *          좌표 수정이 남긴 저장 경고(빈 catalog)는 설치 상태 응답에 실려 고친 사람에게 간다.
 *
 *          좌표가 선 범위의 좌표 수정은 Universe Admin 이상의 일이라 그 역할로 선다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SetupDataSourceRecoordinateTest {

    private static final String USER = "wonho";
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

    /** 좌표를 세워 뒀지만 아직 테이블을 하나도 안 들여온 사람 — 지금 막힌 그 자리다. */
    private void standingWithoutTables() {
        when(settingService.assignedUniverseIdOf(USER)).thenReturn(UNIVERSE_ID);
        when(settingService.universeIdOf(USER)).thenReturn(UNIVERSE_ID);
        when(universeService.defaultDbConnectionForUniverse(UNIVERSE_ID))
                .thenReturn(Optional.of(DbSource.builder()
                        .id(CONNECTION_ID).dbType(DbType.POSTGRESQL)
                        .host("10.0.0.1").port(5432)
                        .schemaName("public").databaseName("analytics").build()));
        when(slVersionService.getMainVersionForUniverse(UNIVERSE_ID))
                .thenReturn(LayerVersionFixtures.withId(MAIN_VERSION_ID, "main"));
        when(semanticLayerService.getSemanticTables(any())).thenReturn(List.of());
        when(settingService.loadSetting(USER)).thenReturn(Setting.builder().userId(USER).build());
        when(seedLoader.countMissingForUniverse(UNIVERSE_ID)).thenReturn(0);
        when(dbConnectionService.updateConnection(anyString(), anyLong(), any()))
                .thenReturn(DbSourceResponseDto.builder().id(CONNECTION_ID).build());
    }

    @Test
    void secondSaveEditsTheStandingConnectionInsteadOfMakingAnother() {
        standingWithoutTables();

        setupService.connectDataSource(USER, CORRECTED);

        ArgumentCaptor<DbSource> edited = ArgumentCaptor.forClass(DbSource.class);
        verify(dbConnectionService).updateConnection(eq(USER), eq(CONNECTION_ID), edited.capture());
        assertThat(edited.getValue().getHost()).isEqualTo("10.0.0.11");
        assertThat(edited.getValue().getDbUserId()).isEqualTo("quvi");

        verify(dbConnectionService, never()).createConnection(any());
        verify(universeCrudService, never()).createForFirstUser(anyString(), anyString(), anyList());
    }

    /** 묶음 이름도 이 폼에서 온다 — 고친 이름이 안 남으면 화면과 저장물이 갈린다. */
    @Test
    void secondSaveAlsoCarriesTheEditedUniverseName() {
        standingWithoutTables();

        setupService.connectDataSource(USER, CORRECTED);

        verify(universeCrudService).rename(UNIVERSE_ID, "영업 데이터");
    }

    /** 위임 연결은 좌표 수정이 그대로 두므로 빈 catalog 경고가 날 수 있다 — 버리면 서버 로그에만 남는다. */
    @Test
    void recoordinateCarriesTheSaveWarningsToTheState() {
        standingWithoutTables();
        when(dbConnectionService.updateConnection(anyString(), anyLong(), any()))
                .thenReturn(DbSourceResponseDto.builder().id(CONNECTION_ID)
                        .warnings(List.of(DbSourceResponseDto.WARNING_CATALOG_UNQUALIFIED)).build());

        SetupStateDto state = setupService.connectDataSource(USER, CORRECTED);

        assertThat(state.warnings()).containsExactly(DbSourceResponseDto.WARNING_CATALOG_UNQUALIFIED);
    }

    /** 들여온 정의들은 옛 좌표로 읽은 것이다 — 좌표만 갈면 가리키는 테이블이 없는 계층이 남는다. */
    @Test
    void coordinatesAreFrozenOnceTablesHaveBeenImported() {
        standingWithoutTables();
        when(semanticLayerService.getSemanticTables(MAIN_VERSION_ID))
                .thenReturn(List.of(SemanticTable.builder().name("orders").build()));

        assertThatThrownBy(() -> setupService.connectDataSource(USER, CORRECTED))
                .isInstanceOf(BusinessException.class);

        verify(dbConnectionService, never()).updateConnection(anyString(), anyLong(), any());
        verify(universeCrudService, never()).rename(anyLong(), anyString());
    }

    /**
     * 배정은 없는데 배포 기본 범위에 선 사람. 그 범위는 운영자의 것이고 그 배포의 배정 없는
     * 사용자 전원이 공유한다 — 여기서 좌표를 고치면 각자가 남의 범위를 고친다.
     */
    @Test
    void standingOnTheDeploymentDefaultStillCannotWrite() {
        when(settingService.assignedUniverseIdOf(USER)).thenReturn(null);
        when(settingService.universeIdOf(USER)).thenReturn(UNIVERSE_ID);

        assertThatThrownBy(() -> setupService.connectDataSource(USER, CORRECTED))
                .isInstanceOf(BusinessException.class);

        verify(dbConnectionService, never()).updateConnection(anyString(), anyLong(), any());
        verify(dbConnectionService, never()).createConnection(any());
    }

    /**
     * 되돌아온 사람의 비밀번호 칸은 비어 있다 — 저장값을 화면에 돌려주지 않기 때문이다. 그 빈 값
     * 그대로 재면 "테스트는 실패하는데 저장은 되는" 화면이 된다. 저장된 소스 id 를 함께 넘겨
     * 병합 규칙이 저장 경로와 같아야 한다.
     */
    @Test
    void connectivityTestMergesOntoTheStandingConnection() {
        standingWithoutTables();

        setupService.testDataSource(USER, CORRECTED);

        verify(connectionTester).test(any(DbSource.class), eq(CONNECTION_ID), eq(USER));
    }

    /** 아직 아무것도 안 세운 사람에게는 병합할 저장물이 없다 — 입력값 그대로 잰다. */
    @Test
    void firstTimeConnectivityTestHasNothingToMerge() {
        when(settingService.assignedUniverseIdOf(USER)).thenReturn(null);
        when(settingService.universeIdOf(USER)).thenReturn(null);

        setupService.testDataSource(USER, CORRECTED);

        verify(connectionTester).test(any(DbSource.class), isNull(), eq(USER));
    }
}
