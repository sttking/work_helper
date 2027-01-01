package com.daquv.quvi.entity;

import java.util.EnumSet;
import java.util.Set;

// NL2SQL·BOT·ORCHESTRATOR 는 정립된 agent 하나씩이고 UTILITY 는 그 셋 어디에도 넣기 어려운 node 의 자리다 — 이름이 일의
// 성격을 말하지 않는 것이 의도다. UTILITY 의 node 가 tool 루프를 돌거나 custom context 를 받게 되면 agent 가 된 것이니
// 정립된 agent 에 넣거나 자기 type 을 세운다(Prospector 가 그렇게 BOT 으로 갔다).
public enum AgentType {
    NL2SQL("User question to SQL to answer — the path chat questions take"),
    BOT("Agents that work on the Semantic Layer and context — the agent a person drives, and Prospector, which reads finished turns on its own and leaves Suggestions"),
    UTILITY("Nodes that belong to no agent above — each called on its own, or shared by several agents' turns"),
    ORCHESTRATOR("Orchestrator — the chat's work agent; calls the data surface over MCP, keeps files in a session workspace");

    // 은퇴한 ANALYTICS 의 node 가 BOT(prospector)과 UTILITY(나머지)로 갈렸다. 저장분의 태그는 어느 node 의 것인지 말하지
    // 않으므로 둘 다로 읽는다 — 버리면 태그가 비어 universal 로 읽힌다.
    private static final String RETIRED_ANALYTICS = "ANALYTICS";

    /**
     * 운영자에게 보이는 한 줄. 이름만으로는 어느 것을 켜야 하는지 알 수 없어서 있는다 — 태그를 고르는
     * 사람이 큐비 내부를 아는 사람이 아닐 수 있다.
     */
    private final String description;

    AgentType(String description) {
        this.description = description;
    }

    public String getDescription() {
        return description;
    }

    /** 저장된 이름을 읽는다. 은퇴한 이름은 지금의 type 으로 옮겨 읽고, 모르는 이름·빈 값은 빈 집합이다 — 던지지 않는다. */
    public static Set<AgentType> fromStored(String name) {
        Set<AgentType> out = EnumSet.noneOf(AgentType.class);
        if (name == null || name.isBlank()) {
            return out;
        }
        String trimmed = name.trim();
        if (RETIRED_ANALYTICS.equals(trimmed)) {
            out.add(BOT);
            out.add(UTILITY);
            return out;
        }
        for (AgentType type : values()) {
            if (type.name().equals(trimmed)) {
                out.add(type);
            }
        }
        return out;
    }
}
