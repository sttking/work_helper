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
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.branch.SlBranchService;
import com.daquv.quvi.service.sl.io.SlImportService;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sql.ConnectionTester;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 설치 흐름의 좌표 수정은 자기 범위의 소스만 고친다. 다른 Universe 도 묶은 DbSource 는 테이블을 아직
 * 안 들여온 범위에서도 저장·연결 테스트 모두 거절하고, 그 DbSource 와 범위 이름은 그대로 남는다 — 고치면 그 Universe 의
 * 질의가 고친 사람이 고른 곳으로 가서 남의 Universe 에 닿는다.
 *
 * Rule: UNI-I1
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SetupRecoordinateStaysInOwnUniverseTest {

    private static final String USER = "customer-c";
    private static final Long UNIVERSE_ID = 802L;
    private static final Long OTHER_UNIVERSE_ID = 803L;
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
            "foo", DbType.POSTGRESQL, "other-db.example", 5432,
            "analytics", "public", null, "x", "y");

    /** 운영자가 다른 Universe 도 쓰는 소스로 조립해 배정한 범위 — 아직 테이블이 없다. */
    @BeforeEach
    void standingOnASharedSourceWithoutTables() {
        when(settingService.assignedUniverseIdOf(USER)).thenReturn(UNIVERSE_ID);
        when(settingService.universeIdOf(USER)).thenReturn(UNIVERSE_ID);
        when(universeService.defaultDbConnectionForUniverse(UNIVERSE_ID))
                .thenReturn(Optional.of(DbSource.builder()
                        .id(CONNECTION_ID).dbType(DbType.POSTGRESQL).host("10.0.0.1").port(5432).build()));
        when(universeService.universeIdsForDbConnection(CONNECTION_ID))
                .thenReturn(List.of(UNIVERSE_ID, OTHER_UNIVERSE_ID));
        LayerVersion main = mock(LayerVersion.class);
        when(main.getVersionId()).thenReturn(MAIN_VERSION_ID);
        when(slVersionService.getMainVersionForUniverse(UNIVERSE_ID)).thenReturn(main);
        when(semanticLayerService.getSemanticTables(any())).thenReturn(List.of());
    }

    @Test
    void savingCoordinatesOfASharedSourceIsRefused() {
        assertThatThrownBy(() -> setupService.connectDataSource(USER, ELSEWHERE))
                .isInstanceOf(BusinessException.class);

        verify(dbConnectionService, never()).updateConnection(anyString(), anyLong(), any());
        verify(universeCrudService, never()).rename(anyLong(), anyString());
    }

    /** 연결 테스트는 저장된 비밀번호를 실어 요청이 고른 곳으로 접속한다 — 저장과 같은 관문이다. */
    @Test
    void testingCoordinatesOfASharedSourceIsRefused() {
        assertThatThrownBy(() -> setupService.testDataSource(USER, ELSEWHERE))
                .isInstanceOf(BusinessException.class);

        verify(connectionTester, never()).test(any(), any(), any());
    }
}
