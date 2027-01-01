package com.daquv.quvi.service.agent;

import com.daquv.quvi.service.SettingService;

import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.config.QuviSettingDefaults;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.dto.tool.ToolDefinition;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.fixture.SettingFixtures;
import com.daquv.quvi.service.sql.PresentationConfig;
import com.daquv.quvi.service.sl.SlVersionService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static com.daquv.quvi.fixture.TestConstants.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.exception.BusinessException;
import org.mockito.quality.Strictness;
import org.mockito.junit.jupiter.MockitoSettings;

/**
 * Purpose: invariant — `QuviRuntimeConfigurationProvider.buildConfiguration` 의 NL2SQL/bot 실행
 *          전 설정 조립 contract. 매 호출의 첫 단계라 여기서 잘못된 config 가 통과하면 후속
 *          agent / 분석 호출 전체가 잘못된 state 로 진행.
 *            (1) **valid userId → Setting load + config 조립**: userId 등 Setting 값 그대로 config 에 매핑.
 *            (2) **Setting null → BusinessException** ("Setting not found for user"). silent
 *                default config 차단.
 *            (3) **null Setting 인자 → BusinessException** ("Setting cannot be null"). fail-fast.
 *            (4) **Overrides 적용**: `dialect=...` 같은 map 이 Setting 위에
 *                덮어씌움. admin debug / per-call tweak path.
 *            (5) **DbSource 없음 → BusinessException** ("Universe 가 설정되지 않아").
 *                main versionId resolve 가 dbConnection 필요 — silent fail 대신 명시 에러.
 *            (6) **NodeConfig 미설정 → IllegalStateException**.
 *                node config 미지정 채 agent 호출하면 LLM call 자체가 안 됨 — 빌드 시점 에러.
 *            (7) **versionId main commit → 그 versionId 그대로 배선 resolve 에 전달** — 지난 main commit 이어도
 *                지금의 main 으로 바꿔 읽지 않는다.
 *            (8) **versionId branch → 그 versionId 가 그대로 전달**.
 *            (9) **versionId not found → IllegalStateException** ("LayerVersion 을 찾을 수
 *                없습니다"). stale versionId silent ignore 차단.
 *           (10) **ExecuteSql 전체 보기 예산은 SQL_AGENT node 의 값만 읽는다** — 다른 node 에 둔 값,
 *                빈 값, 0 이하는 기본 표시(PRODUCTION) 그대로.
 *                step 목록에 SQL_AGENT 가 없는 operator tools 표면도 그 node 의 값을 읽는다.
 *           (11) **tool 표면 조립은 모델 설정 없이 선다** — MCP 로 편집·직접 SQL 만 쓰는 배포는 모델이 없다.
 *           (12) **turn 의 node 조정은 Agent 의 값 위에 얹힌다.**
 *           (13) **versionId 가 빈 질의는 진입에서 active main 을 한 번 풀어 설정·SL·배선이 그 versionId 를 함께 본다** —
 *                main 이 없으면 설정을 제품 기본값으로 읽지 않고 던진다.
 *           (14) **tool 표면(MCP 정방향)은 Branch 의 Tool Tuning 과 함께 배선을 푼다** — 사람이 누른 적용의 표면만 튜닝 없이
 *                푼다.
 *          config 조립 깨지면 잘못된 pipeline / 잘못된 prompt 로 NL2SQL 호출.
 *
 * Rule: CM-C5, CM-I2, NR-I2, NR-I8, SV-C8, SV-C9, SV-C10, CTX-C13
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
public class QuviRuntimeConfigurationProviderTest {

    @Mock
    private SettingService settingService;

    @Mock
    private NodeConfigResolver nodeConfigResolver;

    @Mock
    private SlVersionService slVersionService;

    private QuviRuntimeConfigurationProvider configProvider;

    private Setting testSetting;
    private DbSource testDbConnection;
    private final UniverseService universeService = mock(UniverseService.class);

    @BeforeEach
    public void setUp() {
        configProvider = new QuviRuntimeConfigurationProvider(
                settingService, nodeConfigResolver, slVersionService,
                universeService, SqlAgentLoopTime.fixed());

        testDbConnection = ConnectionFixtures.createPostgresConnection();
        testSetting = SettingFixtures.createSetting(testDbConnection);
        // dialect·schema 좌표는 이제 Setting 이 아니라 Universe 에서 나온다 — 소스가 여럿이면
        // 그중 첫 소스가 기본값이고, 문장은 참조 model 로 자기 소스를 따로 지목한다.
        // 배포 기본 범위가 없는 배포 — 배정값이 그대로 실효 범위다.
        lenient().when(settingService.effectiveUniverseId(any(Setting.class)))
                .thenAnswer(inv -> inv.<Setting>getArgument(0).getUniverseId());
        lenient().when(settingService.universeIdOf(any())).thenReturn(testSetting.getUniverseId());
        when(universeService.defaultDbConnectionForUniverse(testSetting.getUniverseId()))
                .thenReturn(Optional.of(testDbConnection));

        when(nodeConfigResolver.resolve(anyLong(), any(), any(), anyBoolean())).thenReturn(List.of(
                AgentStepConfig.builder()
                        .nodeType(NodeType.SQL_AGENT)
                        .nodeAlias("SQL_AGENT")
                        .build(),
                AgentStepConfig.builder()
                        .nodeType(NodeType.QUVI_BOT)
                        .nodeAlias("QUVI_BOT")
                        .build(),
                AgentStepConfig.builder()
                        .nodeType(NodeType.LABEL)
                        .nodeAlias("LABEL")
                        .build()
        ));

        LayerVersion mainVersion = mock(LayerVersion.class);
        when(mainVersion.getVersionId()).thenReturn(1000L);
        when(slVersionService.findMainVersionForUniverse(any())).thenReturn(Optional.of(mainVersion));
        when(slVersionService.findVersionById(anyLong())).thenReturn(Optional.of(mainVersion));
    }

    @Test
    public void testBuildConfiguration_ValidUserId_ReturnsConfiguration() {
        // Given
        String userId = USER_ID;
        when(settingService.loadSetting(eq(userId), any())).thenReturn(testSetting);

        // When
        QuviRuntimeConfiguration config = configProvider.buildConfiguration(userId);

        // Then
        assertThat(config).isNotNull();
        assertThat(config.getUserId()).isEqualTo(userId);
        verify(settingService).loadSetting(eq(userId), any());
    }

    @Test
    public void testBuildConfiguration_SettingNotFound_ThrowsException() {
        // Given
        String userId = "nonexistent";
        when(settingService.loadSetting(eq(userId), any())).thenReturn(null);

        // When & Then
        assertThatThrownBy(() -> configProvider.buildConfiguration(userId))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Setting not found for user");
    }

    @Test
    public void testBuildConfiguration_NullSetting_ThrowsIllegalArgument() {
        // Given & When & Then
        assertThatThrownBy(() -> configProvider.buildConfiguration((Setting) null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Setting cannot be null");
    }

    @Test
    public void testBuildConfiguration_WithOverrides_AppliesOverrides() {
        // Given
        String userId = USER_ID;
        Map<String, String> overrides = new HashMap<>();
        overrides.put("dialect", "mysql");
        when(settingService.loadSetting(eq(userId), any())).thenReturn(testSetting);

        // When
        QuviRuntimeConfiguration config = configProvider.buildConfiguration(userId, overrides);

        // Then
        assertThat(config).isNotNull();
        assertThat(config.getSemanticDialect()).isEqualTo("mysql");
    }

    @Test
    public void testBuildConfiguration_NoDbConnection_Throws() {
        // Given — DB 없으면 main versionId resolve 불가 → 명시적 에러
        Setting settingWithoutDb = SettingFixtures.createSettingWithoutDb();

        // When & Then
        assertThatThrownBy(() -> configProvider.buildConfiguration(settingWithoutDb))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Universe 가 설정되지 않아");
    }

    @Test
    public void testBuildConfiguration_NoNodeConfigs_Throws() {
        // Given — NodeConfig 없음. dbConnection은 versionId resolve 통과용으로 필요.
        Setting setting = Setting.builder()
                .userId("testuser3")
                .universeId(testDbConnection.getId())
                .build();
        when(nodeConfigResolver.resolve(eq(testDbConnection.getId()), any(), any(), anyBoolean()))
                .thenThrow(new IllegalStateException(
                        "NodeConfig가 없습니다: universeId=" + testDbConnection.getId()));

        // When & Then
        assertThatThrownBy(() -> configProvider.buildConfiguration(setting))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("NodeConfig가 없습니다");
    }

    @Test
    public void testBuildConfiguration_FormerMainCommit_WiringReadAtThatCommit() {
        // Given — 787 은 지난 main commit 이고 지금의 active main 은 1000 이다
        when(settingService.loadSetting(eq(USER_ID), any())).thenReturn(testSetting);

        // When
        configProvider.buildConfiguration(USER_ID, new HashMap<>(), 787L);

        // Then — 배선·context 도 SL 과 같은 787 에서 읽는다
        verify(nodeConfigResolver).resolve(anyLong(), eq(787L), any(), anyBoolean());
    }

    @Test
    public void testBuildConfiguration_VersionIdOnBranch_AgentScopeUsesVersionId() {
        // Given — versionId 가 branch 이면 그 versionId 가 그대로 prompt scope 으로 전달
        when(settingService.loadSetting(eq(USER_ID), any())).thenReturn(testSetting);

        // When
        configProvider.buildConfiguration(USER_ID, new HashMap<>(), 951L);

        // Then
        verify(nodeConfigResolver).resolve(anyLong(), eq(951L), any(), anyBoolean());
    }

    @Test
    public void testBuildConfiguration_VersionIdNotFound_Throws() {
        // Given — 그 versionId 의 version 이 없다
        when(settingService.loadSetting(eq(USER_ID), any())).thenReturn(testSetting);
        when(slVersionService.findVersionById(99999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> configProvider.buildConfiguration(USER_ID, new HashMap<>(), 99999L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("LayerVersion 을 찾을 수 없습니다");
    }
    @Test
    public void customerTurn_settingsAndSlReadTheOneActiveMainResolvedAtEntry() {
        // Given — 두 번째 조회는 그새 오른 main 을 본다. 한 turn 은 한 번만 물어야 한다.
        LayerVersion first = mock(LayerVersion.class);
        when(first.getVersionId()).thenReturn(1000L);
        LayerVersion advanced = mock(LayerVersion.class);
        when(advanced.getVersionId()).thenReturn(2000L);
        when(slVersionService.findMainVersionForUniverse(any()))
                .thenReturn(Optional.of(first), Optional.of(advanced));
        when(settingService.loadSetting(USER_ID, 1000L)).thenReturn(testSetting);

        // When
        QuviRuntimeConfiguration config = configProvider.buildConfiguration(USER_ID);

        // Then — 설정은 명시 versionId 로 읽혔고(아니면 null 이 와 던진다), SL 도 배선도 같은 version 이다
        assertThat(config.getVersionId()).isEqualTo(1000L);
        verify(nodeConfigResolver).resolve(anyLong(), eq(1000L), any(), anyBoolean());
    }

    @Test
    public void customerTurn_noActiveMain_throwsInsteadOfProductDefaultSettings() {
        when(slVersionService.findMainVersionForUniverse(any())).thenReturn(Optional.empty());
        when(settingService.loadSetting(eq(USER_ID), any())).thenReturn(testSetting);

        assertThatThrownBy(() -> configProvider.buildConfiguration(USER_ID))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Main version이 초기화되지 않았습니다");
        verify(settingService, never()).loadSetting(any(), any());
    }

    private Setting settingWithoutModel() {
        return Setting.builder()
                .userId(USER_ID)
                .universeId(testDbConnection.getId())
                .build();
    }

    @Test
    public void toolSurfaceConfiguration_assemblesTheBotSteps() {
        when(settingService.loadSetting(eq(USER_ID), any())).thenReturn(settingWithoutModel());

        QuviRuntimeConfiguration config = configProvider.buildToolSurfaceConfiguration(
                USER_ID, null, AgentType.BOT);

        assertThat(config.getBotAgentSteps()).isNotEmpty();
    }

    @Test
    public void toolSurfaceConfiguration_resolvesWithToolTuning_whileAPersonsApplyResolvesWithoutIt() {
        when(settingService.loadSetting(eq(USER_ID), any())).thenReturn(testSetting);
        when(nodeConfigResolver.resolve(anyLong(), eq(951L), any(), eq(true))).thenReturn(List.of(botStep("tuned")));
        when(nodeConfigResolver.resolve(anyLong(), eq(951L), any(), eq(false))).thenReturn(List.of(botStep("product")));

        QuviRuntimeConfiguration surface = configProvider.buildToolSurfaceConfiguration(
                USER_ID, 951L, AgentType.BOT);
        QuviRuntimeConfiguration apply = configProvider.buildPersonApplySurfaceConfiguration(USER_ID, 951L);

        assertThat(apply.isWithoutToolTuning()).isTrue();
        assertThat(apply.getBotAgentSteps().get(0).getToolDefinitions().get(0).getDescription()).isEqualTo("product");
        assertThat(surface.isWithoutToolTuning()).isFalse();
        assertThat(surface.getBotAgentSteps().get(0).getToolDefinitions().get(0).getDescription()).isEqualTo("tuned");
    }

    private static AgentStepConfig botStep(String description) {
        return AgentStepConfig.builder()
                .nodeType(NodeType.QUVI_BOT)
                .nodeAlias("QUVI_BOT")
                .toolDefinitions(List.of(ToolDefinition.builder().name("ExecuteSql").description(description).build()))
                .build();
    }

    private static AgentStepConfig stepWithResultView(NodeType type, Integer maxChars) {
        NodeOverride ov = new NodeOverride();
        ov.setResultViewMaxChars(maxChars);
        return AgentStepConfig.builder().nodeType(type).nodeOverride(ov).build();
    }

    @Test
    public void execSqlPresentation_readsOnlySqlAgentNode() {
        assertThat(QuviRuntimeConfigurationProvider.execSqlPresentation(List.of(
                stepWithResultView(NodeType.SQL_AGENT, 8000))).getFullViewMaxChars())
                .isEqualTo(8000);
        assertThat(QuviRuntimeConfigurationProvider.execSqlPresentation(List.of(
                stepWithResultView(NodeType.LABEL, 8000),
                stepWithResultView(NodeType.SQL_AGENT, null))))
                .isSameAs(PresentationConfig.EXEC_SQL);
        assertThat(QuviRuntimeConfigurationProvider.execSqlPresentation(List.of(
                stepWithResultView(NodeType.SQL_AGENT, 0))))
                .isSameAs(PresentationConfig.EXEC_SQL);
    }

    @Test
    public void theOperatorToolSurfaceReadsTheSqlAgentPageSizeToo() {
        when(settingService.loadSetting(eq(USER_ID), any())).thenReturn(testSetting);
        when(nodeConfigResolver.resolve(anyLong(), eq(951L), any(), anyBoolean())).thenReturn(List.of(botStep("d")));

        assertThat(configProvider.buildToolSurfaceConfiguration(USER_ID, 951L, AgentType.BOT).getExecSqlPresentation())
                .isSameAs(PresentationConfig.EXEC_SQL);

        when(nodeConfigResolver.configOf(anyLong(), eq(951L), eq(NodeType.SQL_AGENT))).thenReturn(Optional.of(
                NodeConfig.builder().nodeType(NodeType.SQL_AGENT).nodeOverride("{\"resultViewMaxChars\":2000}").build()));

        assertThat(configProvider.buildToolSurfaceConfiguration(USER_ID, 951L, AgentType.BOT).getExecSqlPresentation()
                .getFullViewMaxChars()).isEqualTo(2000);
    }

    @Test
    public void aTurnWithNodeOverridesLayersThemOverTheAgentValue() {
        String userId = USER_ID;
        when(settingService.loadSetting(eq(userId), any())).thenReturn(testSetting);
        NodeOverride agent = new NodeOverride();
        agent.setEffort("high");
        agent.setMaxIterations(30);
        when(nodeConfigResolver.resolve(anyLong(), any(), any(), anyBoolean())).thenReturn(List.of(
                AgentStepConfig.builder().nodeType(NodeType.QUVI_BOT).nodeAlias("QUVI_BOT").nodeOverride(agent).build(),
                AgentStepConfig.builder().nodeType(NodeType.SQL_AGENT).nodeAlias("SQL_AGENT").nodeOverride(agent).build()));
        NodeOverride trigger = new NodeOverride();
        trigger.setEffort("low");

        QuviRuntimeConfiguration config = configProvider.buildConfiguration(userId, null, null,
                new TurnNodeOverrides(Map.of(NodeType.QUVI_BOT, trigger)));

        NodeOverride bot = config.getBotAgentSteps().get(0).getNodeOverride();
        assertThat(bot.getEffort()).isEqualTo("low");
        assertThat(bot.getMaxIterations()).isEqualTo(30);
        assertThat(config.getAgentSteps().get(0).getNodeOverride().getEffort()).isEqualTo("high");
        assertThat(config.getTurnNodeOverrides()).isNotNull();
    }
}
