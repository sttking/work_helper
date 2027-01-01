package com.daquv.quvi.service.setup;

import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.universe.UniverseConfigService;
import com.daquv.quvi.service.universe.UniverseCrudService;
import com.daquv.quvi.service.universe.UniverseService;

import com.daquv.quvi.config.bootstrap.SeedLoader;
import com.daquv.quvi.dto.setup.DataSourceSetupRequest;
import com.daquv.quvi.dto.setup.SetupStateDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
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
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — <b>배포가 기본 범위를 정했다는 것은 "이 배포에서 배정 공백은 미완 설치가
 *          아니라 정상 상태다" 라는 선언이다.</b> 그 배포의 배정 없는 사용자는 설치 흐름의 대상이
 *          아니고(설치 화면 대신 자기 화면으로 간다), 첫 조립도 거절된다 — 열어 두면 전원이
 *          운영자가 세워 둔 범위를 두고 각자 자기 범위를 만들어 나간다.
 *
 *          이 판정은 예전에 web 엣지의 배포 토글이 함께 쥐고 있었다. 토글이 사라진 뒤로 이 자리가
 *          혼자 지므로, 여기가 깨지면 그 배포의 화면이 곧바로 "DB 를 연결해주세요" 로 바뀐다.
 *
 * Rule: AR-C4, UNI-I13
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SetupDeploymentDefaultUniverseTest {

    private static final String USER = "wonho";
    private static final Long DEFAULT_UNIVERSE_ID = 1L;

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

    /** 기본 범위를 정한 배포. 그 범위는 운영자가 이미 갖춰 뒀다. */
    private void deploymentHasADefaultUniverse() {
        when(settingService.assignedUniverseIdOf(USER)).thenReturn(null);
        when(settingService.deploymentDefaultUniverseId()).thenReturn(DEFAULT_UNIVERSE_ID);
        when(settingService.universeIdOf(USER)).thenReturn(DEFAULT_UNIVERSE_ID);
        when(universeService.defaultDbConnectionForUniverse(DEFAULT_UNIVERSE_ID))
                .thenReturn(Optional.of(DbSource.builder()
                        .id(7L).dbType(DbType.POSTGRESQL).host("127.0.0.1").port(5432)
                        .schemaName("public").databaseName("quvi").build()));
        when(slVersionService.getMainVersionForUniverse(DEFAULT_UNIVERSE_ID))
                .thenReturn(LayerVersion.builder().build());
        when(semanticLayerService.getSemanticTables(any())).thenReturn(List.of());
        when(settingService.loadSetting(USER)).thenReturn(Setting.builder().build());
    }

    /**
     * 모델도 언어모델도 안 보이는 상태로 물어도 done 이다 — 그 범위를 갖추는 것은 운영자의 일이라
     * 이 사람이 밟을 칸이 없다. 여기서 남은 칸을 열면 공유 범위를 각자 고치게 된다.
     */
    @Test
    void userStandingOnTheDeploymentDefaultIsNotASetupCandidate() {
        deploymentHasADefaultUniverse();

        assertThat(setupService.stateOf(USER).step()).isEqualTo(SetupStateDto.STEP_DONE);
    }

    @Test
    void userStandingOnTheDeploymentDefaultCannotAssembleTheirOwnUniverse() {
        deploymentHasADefaultUniverse();

        assertThatThrownBy(() -> setupService.connectDataSource(USER, new DataSourceSetupRequest(
                "내 데이터", DbType.POSTGRESQL, "127.0.0.1", 5432, "quvi", "public", null, "u", "p")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("이미 Universe 에 속해 있습니다");

        verify(universeCrudService, never()).createForFirstUser(any(), any(), any());
        verify(dbConnectionService, never()).createConnection(any());
    }

    /** 기본 범위를 안 정한 배포에서는 배정 공백이 곧 미완 설치다 — master 가 발급만 한 계정 포함. */
    @Test
    void withoutADeploymentDefaultAnEmptyAssignmentMeansSetupIsUnfinished() {
        when(settingService.assignedUniverseIdOf(USER)).thenReturn(null);
        when(settingService.deploymentDefaultUniverseId()).thenReturn(null);

        assertThat(setupService.stateOf(USER).step()).isEqualTo(SetupStateDto.STEP_DATASOURCE);
    }
}
