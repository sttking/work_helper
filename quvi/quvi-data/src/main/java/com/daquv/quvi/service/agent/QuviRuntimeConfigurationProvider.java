package com.daquv.quvi.service.agent;

import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseService;

import com.daquv.quvi.config.QuviRuntimeConfiguration;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.config.QuviSettingDefaults;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.dto.setting.Setting;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sql.PresentationConfig;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class QuviRuntimeConfigurationProvider {

    private final SettingService settingService;
    private final NodeConfigResolver nodeConfigResolver;
    private final SlVersionService slVersionService;
    private final UniverseService universeService;
    private final SqlAgentLoopTime sqlAgentLoopTime;

    public QuviRuntimeConfiguration buildConfiguration(
            String userId,
            Map<String, String> overrides) {
        return buildConfiguration(userId, overrides, null);
    }

    public QuviRuntimeConfiguration buildConfiguration(
            String userId,
            Map<String, String> overrides,
            Long versionId) {

        return buildConfiguration(userId, overrides, versionId, null, null, true, null, false);
    }

    /**
     * @param requestedEffortPreset 요청이 고른 Effort Preset. null 이면 version 의 기본값이다 — version 이 꺼 두었으면 어느 것도
     *                              걸리지 않는다
     */
    public QuviRuntimeConfiguration buildConfiguration(
            String userId,
            Map<String, String> overrides,
            Long versionId,
            TurnNodeOverrides turnNodeOverrides,
            String requestedEffortPreset) {

        return buildConfiguration(userId, overrides, versionId, null, turnNodeOverrides, true,
                requestedEffortPreset, false);
    }

    /**
     * @param turnNodeOverrides non-null 이면 이 turn 의 node 조정이 Agent 의 node 조정 위에 얹히고, 개인 조정은 받지 않는다 —
     *                          비어 있어도 같다. 사람 없이 도는 turn(Conversation Trigger)이 쓴다: 저장한 사람의 개인 조정이
     *                          배치의 모델을 바꾸지 않게.
     */
    public QuviRuntimeConfiguration buildConfiguration(
            String userId,
            Map<String, String> overrides,
            Long versionId,
            TurnNodeOverrides turnNodeOverrides) {

        return buildConfiguration(userId, overrides, versionId, null, turnNodeOverrides, true, null, false);
    }

    /**
     * tool 표면 하나만 쓰는 호출자용 — {@code surfaceType} 밖 node 의 prompt·tool·response_format 을
     * <b>조회하지 않는다</b>. MCP forward 는 tool call 마다 config 를 새로 조립하는데 실제로 읽는 건
     * 그 표면의 step 목록 하나뿐이라, 전 node resolve 는 그대로 낭비되는 쿼리가 된다.
     *
     * <p><b>계약</b>: 돌려받은 config 에서 {@code surfaceType} 밖 step 목록(NL2SQL 이면
     * {@code agentSteps} 등)은 비어 있다. 그 Agent을 조립하는 데 쓰지 말 것 — node 가 조용히
     * 사라진 것처럼 보인다.
     *
     * <p>Branch 면 그 Tool Tuning 설명을 입히고, 이 config 로 지은 dispatcher 가 응답 규칙도 함께 건다. main 에는 둘 다 닿지 않는다.
     */
    public QuviRuntimeConfiguration buildToolSurfaceConfiguration(
            String userId,
            Long versionId,
            AgentType surfaceType) {

        return buildConfiguration(userId, null, versionId, Set.of(surfaceType), null, true, null, false);
    }

    /**
     * 사람이 누른 적용(확인 카드·Suggestion)이 부르는 편집 도구의 표면 — {@link #buildToolSurfaceConfiguration} 과 같되 Branch 여도
     * Tool Tuning 을 입히지 않는다. 그 응답은 agent 가 아니라 누른 사람의 화면이 읽는다.
     */
    public QuviRuntimeConfiguration buildPersonApplySurfaceConfiguration(String userId, Long versionId) {
        return buildConfiguration(userId, null, versionId, Set.of(AgentType.BOT), null, false, null, false);
    }

    private QuviRuntimeConfiguration buildConfiguration(
            String userId,
            Map<String, String> overrides,
            Long versionId,
            Set<AgentType> agentScope,
            TurnNodeOverrides turnNodeOverrides,
            boolean toolTuning,
            String requestedEffortPreset,
            boolean effortPresetSettled) {

        // active main 은 설정을 읽기 전에 여기서 한 번 푼다 — 설정 층이 따로 풀면 그 사이 main 이 오를 때 한 turn 이
        // 한 main 의 LLM·agent 설정과 다른 main 의 SL 로 돈다.
        Long resolvedVersionId = versionId != null ? versionId
                : activeMainVersionId(settingService.universeIdOf(userId), userId);

        // LLM·agent 설정은 version 의 값이다 — branch 에서 도는 질의는 그 branch 의 값으로 돈다.
        Setting setting = settingService.loadSetting(userId, resolvedVersionId);

        if (setting == null) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND, "Setting not found for user: " + userId);
        }

        return buildConfiguration(setting, overrides, resolvedVersionId, agentScope, turnNodeOverrides,
                toolTuning, requestedEffortPreset, effortPresetSettled);
    }

    public QuviRuntimeConfiguration buildConfiguration(Setting setting, Map<String, String> overrides) {
        return buildConfiguration(setting, overrides, null);
    }

    public QuviRuntimeConfiguration buildConfiguration(Setting setting, Map<String, String> overrides, Long versionId) {
        return buildConfiguration(setting, overrides, versionId, null, null, true, null, false);
    }

    private QuviRuntimeConfiguration buildConfiguration(Setting setting, Map<String, String> overrides,
                                                        Long versionId, Set<AgentType> agentScope,
                                                        TurnNodeOverrides turnNodeOverrides,
                                                        boolean toolTuning, String requestedEffortPreset,
                                                        boolean effortPresetSettled) {
        if (setting == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Setting cannot be null");
        }

        Map<String, String> effectiveOverrides = overrides != null ? overrides : new HashMap<>();

        log.debug("Building QuviRuntimeConfiguration - userId: {}, overrides: {}",
                setting.getUserId(), effectiveOverrides);

        // 좌표(dialect·schema)는 이제 Setting 이 직접 들지 않는다 — anchor 인 Universe 에서 푼다.
        // 소스가 여럿이면 이 값은 <b>기본값</b>이다: 문장이 참조 semantic table 로 자기 소스를 지목하면
        // 실행은 그쪽으로 가고, 아무 semantic table 도 안 짚은 문장만 이 좌표로 간다.
        DbSource dbConnection = universeService
                .defaultDbConnectionForUniverse(settingService.effectiveUniverseId(setting)).orElse(null);

        Long resolvedVersionId = versionId != null ? versionId
                : activeMainVersionId(settingService.effectiveUniverseId(setting), setting.getUserId());

        // 모르는 versionId 를 그대로 넘기면 배선은 그 자리에서 기본값으로 서 버린다 — 여기서 던진다.
        if (versionId != null && slVersionService.findVersionById(versionId).isEmpty()) {
            throw new IllegalStateException("versionId=" + versionId + " 의 LayerVersion 을 찾을 수 없습니다");
        }

        // NodeConfig 1회 resolve → (agentScope 가 있으면 그 범위의) 모든 node 설정. main commit 도 그 versionId 그대로
        // 넘긴다 — 비워 넘기면 resolver 가 main 을 다시 물어, 그새 merge 가 끼면 SL 과 배선이 서로 다른 main 을 본다.
        List<AgentStepConfig> allSteps = nodeConfigResolver.resolve(
                settingService.effectiveUniverseId(setting), resolvedVersionId, agentScope, toolTuning);
        // Effort Preset 을 먼저 얹는다 — 사람 없이 도는 turn 의 node 조정은 그 위에서 이긴다.
        String effortPreset = effortPresetSettled ? requestedEffortPreset
                : EffortPresets.resolve(setting, requestedEffortPreset);
        allSteps = EffortPresets.applyTo(allSteps, effortPreset);
        if (turnNodeOverrides != null) {
            allSteps = turnNodeOverrides.applyTo(allSteps);
        }

        // allowedModes로 분류
        List<AgentStepConfig> agentSteps = filterByType(allSteps, AgentType.NL2SQL);
        List<AgentStepConfig> botAgentSteps = filterByType(allSteps, AgentType.BOT);
        List<AgentStepConfig> utilityAgentSteps = filterByType(allSteps, AgentType.UTILITY);

        QuviRuntimeConfiguration.QuviRuntimeConfigurationBuilder builder = QuviRuntimeConfiguration.builder()
                .agentSteps(agentSteps)
                .botAgentSteps(botAgentSteps)
                .utilityAgentSteps(utilityAgentSteps)
                .orchestratorAgentSteps(filterByType(allSteps, AgentType.ORCHESTRATOR))
                .quviBotMaxOverflowRecovery(setting.getQuviBotMaxOverflowRecovery() != null ?
                        setting.getQuviBotMaxOverflowRecovery() : QuviSettingDefaults.QUVI_BOT_MAX_OVERFLOW_RECOVERY)
                .execSqlPresentation(agentScope == null || agentScope.contains(AgentType.NL2SQL)
                        ? execSqlPresentation(agentSteps)
                        : execSqlPresentationOf(settingService.effectiveUniverseId(setting), resolvedVersionId))
                .sqlAgentLoopTimeMs(sqlAgentLoopTime.limitMs(agentSteps))
                .userId(setting.getUserId())
                .turnNodeOverrides(turnNodeOverrides)
                .withoutToolTuning(!toolTuning)
                .effortPreset(effortPreset)
                .versionId(resolvedVersionId);

        if (dbConnection != null) {
            builder.semanticDialect(dbConnection.resolveDialect());
        } else {
            builder.semanticDialect(null);
        }

        applyOverrides(builder, effectiveOverrides);

        return builder.build();
    }

    private Long activeMainVersionId(Long universeId, String userId) {
        if (universeId == null) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND,
                    "Universe 가 설정되지 않아 main version을 결정할 수 없습니다 (userId=" + userId + ")");
        }
        return slVersionService.findMainVersionForUniverse(universeId)
                .map(LayerVersion::getVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Main version이 초기화되지 않았습니다 (universeId=" + universeId + ")"));
    }

    public QuviRuntimeConfiguration buildConfiguration(String userId) {
        return buildConfiguration(userId, null);
    }

    public QuviRuntimeConfiguration buildConfiguration(Setting setting) {
        return buildConfiguration(setting, null);
    }

    /** SQL_AGENT node 의 {@code resultViewMaxChars} 를 page 예산으로 얹은 양식. 값이 없으면 기본 page({@code EXEC_SQL}). */
    static PresentationConfig execSqlPresentation(List<AgentStepConfig> agentSteps) {
        return execSqlPresentation(agentSteps.stream()
                .filter(s -> s.getNodeType() == NodeType.SQL_AGENT)
                .findFirst()
                .map(AgentStepConfig::getNodeOverride)
                .orElse(null));
    }

    // operator tools 의 ExecuteSql 도 같은 page 를 쓰는데 그 표면의 step 목록에는 SQL_AGENT 가 없다 — prompt·tool 은 풀지 않고
    // 그 node 의 조정만 읽는다.
    private PresentationConfig execSqlPresentationOf(Long universeId, Long versionId) {
        return execSqlPresentation(nodeConfigResolver.configOf(universeId, versionId, NodeType.SQL_AGENT)
                .map(NodeOverrideJson::parse)
                .orElse(null));
    }

    private static PresentationConfig execSqlPresentation(NodeOverride override) {
        Integer maxChars = override == null ? null : override.getResultViewMaxChars();
        if (maxChars == null || maxChars <= 0) {
            return PresentationConfig.EXEC_SQL;
        }
        return PresentationConfig.PRODUCTION.toBuilder().fullViewMaxChars(maxChars).build();
    }

    private static List<AgentStepConfig> filterByType(List<AgentStepConfig> allSteps, AgentType type) {
        return allSteps.stream()
                .filter(s -> s.getNodeType().allowedIn(type))
                .collect(Collectors.toList());
    }

    private void applyOverrides(QuviRuntimeConfiguration.QuviRuntimeConfigurationBuilder builder,
                                Map<String, String> overrides) {
        if (overrides == null || overrides.isEmpty()) {
            return;
        }
        if (overrides.containsKey("dialect")) {
            builder.semanticDialect(overrides.get("dialect"));
        }
    }

}
