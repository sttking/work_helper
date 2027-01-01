package com.daquv.quvi.service.setup;

import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.universe.UniverseConfigService;
import com.daquv.quvi.service.universe.UniverseCrudService;
import com.daquv.quvi.service.universe.UniverseService;

import com.daquv.quvi.config.bootstrap.SeedLoader;
import com.daquv.quvi.dto.setup.SetupStateDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.fixture.LayerVersionFixtures;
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
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 접속 정보를 아직 못 받은 사람은 <b>이름만으로 자리를 세우고</b> 언어모델부터
 *          붙일 수 있다. 자리를 아예 안 만들 수는 없다: 범위는 DB 소스를 하나 이상 들어야 서고,
 *          언어모델 값은 그 범위에 붙는 값이라 범위가 없으면 쓸 곳이 없다.
 *
 *          잠그는 주장: <b>붙을 좌표가 없는 자리는, 다른 무엇을 갖췄든 DB Source 칸을 먼저 묻는다.</b>
 *          테이블도 첫 질문도 그 좌표 위에 서기 때문이다. 그리고 그 좌표로는 테이블 목록을 읽지
 *          않는다 — 드라이버가 내는 원인 문자열은 무엇을 해야 하는지 말해 주지 않는다.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SetupDeferredCoordinateTest {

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

    /**
     * 이름과 DB 종류만으로 세운 자리. 언어모델까지 붙여 뒀다 — 그래도 좌표가 먼저라는 것을 재기
     * 위해서다(안 붙였으면 언어모델 칸이 답이 되어 무엇이 이겼는지 알 수 없다).
     */
    private void seatWithHost(String host) {
        when(settingService.assignedUniverseIdOf(USER)).thenReturn(UNIVERSE_ID);
        when(universeService.defaultDbConnectionForUniverse(UNIVERSE_ID))
                .thenReturn(Optional.of(DbSource.builder()
                        .id(CONNECTION_ID).dbType(DbType.POSTGRESQL).host(host).build()));
        when(universeService.nameOf(UNIVERSE_ID)).thenReturn("영업 데이터");
        when(slVersionService.getMainVersionForUniverse(UNIVERSE_ID))
                .thenReturn(LayerVersionFixtures.withId(MAIN_VERSION_ID, "main"));
        when(semanticLayerService.getSemanticTables(any())).thenReturn(List.of());
        when(settingService.loadSetting(USER)).thenReturn(Setting.builder()
                .userId(USER).build());
        when(seedLoader.countMissingForUniverse(UNIVERSE_ID)).thenReturn(0);
    }

    @Test
    void aSeatWithoutCoordinatesKeepsAskingForTheDatasource() {
        seatWithHost(null);

        SetupStateDto state = setupService.stateOf(USER);

        assertThat(state.step()).isEqualTo(SetupStateDto.STEP_DATASOURCE);
        // 자리는 있다 — 화면은 이것으로 "처음 붙이기" 와 "좌표만 못 채움" 을 가른다.
        assertThat(state.universeId()).isEqualTo(UNIVERSE_ID);
    }

    /** 공백도 좌표가 아니다 — 폼이 빈 칸을 빈 문자열로 실어 보낸다. */
    @Test
    void blankHostIsNotACoordinateEither() {
        seatWithHost("   ");

        assertThat(setupService.stateOf(USER).step()).isEqualTo(SetupStateDto.STEP_DATASOURCE);
    }

    /** 좌표가 채워지면 그때 다음 칸으로 넘어간다 — 이 게이트가 영구히 붙잡으면 안 된다. */
    @Test
    void aFilledCoordinateMovesOnToTables() {
        seatWithHost("10.0.0.11");

        assertThat(setupService.stateOf(USER).step()).isEqualTo(SetupStateDto.STEP_TABLES);
    }

    /** 한 줄은 카탈로그가 정한다 — 같은 좌표를 가진 다른 소스가 있으면 다른 화면은 기본 스키마를 붙여 부른다. */
    @Test
    void theConnectionLabelIsTheCatalogsNotOneComposedFromThisSourceAlone() {
        seatWithHost("10.0.0.11");
        when(dbConnectionService.labelsByConnectionId()).thenReturn(Map.of(CONNECTION_ID, "catalog-line"));

        assertThat(setupService.stateOf(USER).connectionLabel()).isEqualTo("catalog-line");
    }

    @Test
    void tableListRefusesWhileTheCoordinateIsEmpty() {
        seatWithHost(null);

        assertThatThrownBy(() -> setupService.tables(USER))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("접속 정보");

        verify(informationSchemaService, never()).getTables(any(), any());
    }
}
