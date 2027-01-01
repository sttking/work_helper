package com.daquv.quvi.service.agent;

import com.daquv.quvi.config.QuviSettingDefaults;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/**
 * SQL agent 루프 한 번이 돌 수 있는 시간 — SQL_AGENT node 의 값(없으면 node 종류의 기본값)이고, 배포 천장을 넘지 않는다.
 * 루프를 끝내는 쪽과 그 루프를 기다리는 쪽(Eval)이 이 값 하나를 읽는다.
 */
@Component
public class SqlAgentLoopTime {

    static final long DEFAULT_CEILING_MS = 1_200_000L;

    // Spring 밖에서 세운 것(fixed)은 node 값을 읽지 않는다.
    private final NodeConfigResolver nodeConfigResolver;
    private final long ceilingMs;

    @Autowired
    public SqlAgentLoopTime(NodeConfigResolver nodeConfigResolver,
                            @Value("${quvi.sql-agent.loop-time-ceiling-ms:1200000}") long ceilingMs) {
        this.nodeConfigResolver = nodeConfigResolver;
        this.ceilingMs = ceilingMs > 0 ? ceilingMs : DEFAULT_CEILING_MS;
    }

    /** node 값 없이 기본값과 기본 천장만으로 푸는 것 — Spring 밖 조립과 테스트용. */
    public static SqlAgentLoopTime fixed() {
        return new SqlAgentLoopTime(null, DEFAULT_CEILING_MS);
    }

    public long limitMs(NodeOverride sqlAgentOverride) {
        Integer seconds = sqlAgentOverride != null ? sqlAgentOverride.getMaxLoopSeconds() : null;
        long ms = 1000L * (seconds != null && seconds > 0 ? seconds : QuviSettingDefaults.SQL_AGENT_MAX_LOOP_SECONDS);
        return Math.min(ms, ceilingMs);
    }

    public long limitMs(List<AgentStepConfig> steps) {
        NodeOverride override = steps == null ? null : steps.stream()
                .filter(s -> s.getNodeType() == NodeType.SQL_AGENT)
                .findFirst()
                .map(AgentStepConfig::getNodeOverride)
                .orElse(null);
        return limitMs(override);
    }

    /** 그 Universe·version 의 질문이 쓰는 값. */
    public long limitMs(Long universeId, Long versionId) {
        if (nodeConfigResolver == null || universeId == null) {
            return limitMs((NodeOverride) null);
        }
        return limitMs(nodeConfigResolver.resolve(universeId, versionId, Set.of(AgentType.NL2SQL)));
    }
}
