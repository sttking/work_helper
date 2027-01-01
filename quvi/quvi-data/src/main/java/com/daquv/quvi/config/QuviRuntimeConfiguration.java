package com.daquv.quvi.config;

import com.daquv.quvi.service.agent.EffortPresets;
import com.daquv.quvi.service.agent.NodeEffort;
import com.daquv.quvi.service.agent.NodeOverride;
import com.daquv.quvi.service.agent.AgentStepConfig;
import com.daquv.quvi.service.agent.TurnNodeOverrides;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.service.sql.PresentationConfig;
import com.daquv.quvi.dto.query.SqlExecutionOption;
import lombok.Builder;
import lombok.Value;

import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

@Value
@Builder(toBuilder = true)
public class QuviRuntimeConfiguration {

    String semanticDialect;

    SqlExecutionOption sqlExecutionOption;

    String userId;

    // NotNull. customer flow = active main의 LayerVersion versionId, branch flow = branch versionId.
    Long versionId;

    List<AgentStepConfig> agentSteps;

    List<AgentStepConfig> botAgentSteps;

    // turn 안에서 도는 UTILITY node(CONTEXT_COMPACT)를 turn 의 version·turnNodeOverrides 로 읽는 자리. 질문 경로 밖에서 따로
    // 불리는 UTILITY node 는 이 목록이 아니라 setting 으로 직접 읽는다.
    List<AgentStepConfig> utilityAgentSteps;

    // chat turn 의 Orchestrator 가 읽는 자리 — 따로 resolve 하면 그새 오른 main 이나 turn 과 다른 version 의 배선을 받는다.
    List<AgentStepConfig> orchestratorAgentSteps;

    int quviBotMaxOverflowRecovery;

    // 사람 없이 도는 turn(Conversation Trigger)만 싣는다. null = 보통의 turn. 위의 단계 목록에는 이미 얹혀 있다.
    TurnNodeOverrides turnNodeOverrides;

    // true = 위의 단계 목록이 Tool Tuning 설명 없이 풀렸다(사람이 누른 적용). 그 위에 함께 세우는 도구의 설명도, 응답 규칙도 걸지 않는다.
    boolean withoutToolTuning;

    // 이 turn 이 도는 Effort Preset. null = 없음. 위의 단계 목록에는 이미 얹혀 있다 — Orchestrator 가 맡기는 질문에 같은 단계를 싣는 자리.
    String effortPreset;

    // ExecuteSql 도구 응답(agent self-correction)이 SQL 결과를 보이는 표시 규칙(단일 렌더러 ResultPresentation 소비).
    // PresentationConfig.PRODUCTION 위에 page 예산을 얹는다 — SQL_AGENT node 의
    // resultViewMaxChars, 비면 기본 8,000자(EXEC_SQL). null이면 소비처에서 EXEC_SQL 폴백.
    PresentationConfig execSqlPresentation;

    // SQL agent 루프 한 번의 시간 상한(ms) — SqlAgentLoopTime 이 푼 값. 0 = 풀지 않은 조립이라 소비처가 기본값으로 선다.
    long sqlAgentLoopTimeMs;

    /** 이 turn 의 Effort Preset 으로 질문에 답하는 node 마다 건 생각 수준. 단계 없이 도는 turn 이면 빈 목록. */
    public List<NodeEffort> nodeEfforts() {
        List<AgentStepConfig> steps = Stream.of(orchestratorAgentSteps, agentSteps)
                .filter(Objects::nonNull).flatMap(List::stream).toList();
        return EffortPresets.nodeEfforts(steps, effortPreset, null);
    }

    /** SQL_AGENT node 의 MakeDataResponse 가 거듭 못 채울 때 모델이 직접 옮긴 숫자로 답해도 되는가. 비면 끔. */
    public boolean dataResponseFallback() {
        if (agentSteps == null) {
            return QuviSettingDefaults.DATA_RESPONSE_FALLBACK;
        }
        return agentSteps.stream()
                .filter(s -> s.getNodeType() == NodeType.SQL_AGENT)
                .findFirst()
                .map(AgentStepConfig::getNodeOverride)
                .map(NodeOverride::getDataResponseFallback)
                .orElse(QuviSettingDefaults.DATA_RESPONSE_FALLBACK);
    }
}
