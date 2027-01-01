package com.daquv.quvi.service.agentcustomcontext;

import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

import com.daquv.quvi.entity.AgentType;

/**
 * custom context 항목이 실릴 agent — 저장된 값(개인 소유는 행의 {@code agent_types} 컬럼, universe 소유는 version 의 배선)의
 * 읽고 쓰는 형태.
 *
 * <p><b>빈 값은 {@code NL2SQL} 이다 — universal 이 아니다</b>. prompt·tool 의 같은 이름과
 * 반대인데, 저쪽은 제품이 심어 빈 값이 저작 의도이고 이쪽은 이 축이 생기기 전에 쓰인 것이라 빈 값이
 * 부재다. universal 로 읽으면 다른 agent 가 열리는 순간 질의용으로 쓴 지시가 전부 거기로 들어간다.
 *
 * <p>저장 형태는 enum 선언 순서로 이은 {@code NL2SQL,BOT} 이다 — diff 화면에 그대로 나가는 값이라
 * 같은 집합이 같은 문자열이어야 한다.
 */
public final class CustomContextAgentTypes {

    // 옛 text_store(AGENT_CUSTOM_CONTEXT) 칸의 fieldName — 옮기기 전 배포에 남은 키라 바꾸지 않는다.
    public static final String FIELD = "pipelineTypes";

    private CustomContextAgentTypes() {
    }

    public static Set<AgentType> defaults() {
        return EnumSet.of(AgentType.NL2SQL);
    }

    /** 이 agent 에 custom context 를 실을 수 있는가 — 받는 node 가 하나도 없는 type(UTILITY)은 고를 자리가 아니다. */
    public static boolean loadable(AgentType agentType) {
        return !CustomContextNodes.consuming(agentType).isEmpty();
    }

    /** 읽지 못하는 값도 기본값으로 떨어뜨린다 — 모르는 이름 때문에 항목이 어디에도 안 실리면 안 된다. */
    public static Set<AgentType> parse(String stored) {
        if (stored == null || stored.isBlank()) {
            return defaults();
        }
        Set<AgentType> out = EnumSet.noneOf(AgentType.class);
        for (String token : stored.split(",")) {
            out.addAll(AgentType.fromStored(token));
        }
        return out.isEmpty() ? defaults() : out;
    }

    public static String format(Set<AgentType> agentTypes) {
        Set<AgentType> ordered = agentTypes == null || agentTypes.isEmpty()
                ? defaults() : EnumSet.copyOf(agentTypes);
        return ordered.stream().map(Enum::name).collect(Collectors.joining(","));
    }
}
