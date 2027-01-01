package com.daquv.quviagent.customcontext;

import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * quvi-data 의 custom context 한 줄이 실리는 자리 — target agent({@code agent_types})와 실릴 node({@code nodes})를 quvi-data 가 읽는 그대로
 * 읽고 쓴다. 사람 소유 줄과 옛 commit 은 quvi-data 가 쓰던 것이고 기동 이행이 지금도 고치므로, 어느 줄이 Orchestrator 에 실리는지·memory 둘이 겹치는지·새 줄에 무엇을
 * 적는지가 quvi-data 와 한 글자도 달라서는 안 된다.
 *
 * <p>함정: agent·node 표는 quvi-data 의 {@code AgentType}·{@code NodeType}·{@code PromptType} 을 옮겨 적은 것이다 — 그쪽에 node 가 늘거나
 * custom context 를 받는 node 가 바뀌면 여기도 같이 바꾼다. 어긋나면 quvi-data 가 쓴 저장 형태(이름 순서)와 다른 글이 나와 commit 이
 * 매번 "바뀐 것" 으로 찍히고, 모르는 이름으로 읽혀 버려진 node 때문에 실리던 줄이 빠진다.
 */
public final class CustomContextPlacement {

    /** quvi-data 의 {@code AgentType} — 선언 순서가 저장 형태의 순서다. */
    enum Agent { NL2SQL, BOT, UTILITY, ORCHESTRATOR }

    /** quvi-data 의 {@code NodeType} — 선언 순서가 저장 형태의 순서다. */
    enum Node {
        SCHEMA_LINKING(Agent.NL2SQL, true),
        EXPRESSION_LINKING(Agent.NL2SQL, false),
        SQL_AGENT(Agent.NL2SQL, true),
        QUVI_BOT(Agent.BOT, true),
        CONTEXT_COMPACT(Agent.UTILITY, false),
        LABEL(Agent.NL2SQL, true),
        ORCHESTRATOR(Agent.ORCHESTRATOR, true),
        // 아래 node 들은 이 agent 에 없어도 quvi-data 의 행이 이 이름을 든다 — 빼면 그 행의 자리가 달리 읽힌다.
        UTTERANCE_REWRITE(Agent.UTILITY, false),
        REWRITE_ADVERSARY(Agent.UTILITY, false),
        PROSPECTOR(Agent.BOT, true),
        DOCUMENT_INDEXER(Agent.UTILITY, false),
        LABEL_REVIEW(Agent.UTILITY, false),
        ANALYSIS_INTENT(Agent.UTILITY, false),
        STARTER_HARVEST(Agent.UTILITY, false),
        SQL_BRIEF(Agent.UTILITY, false);

        private final Agent agent;
        /** 그 node 의 prompt 가 {@code custom_context} 자리를 선언한다. */
        private final boolean consumes;

        Node(Agent agent, boolean consumes) {
            this.agent = agent;
            this.consumes = consumes;
        }

        static Node byStoredName(String name) {
            for (Node n : values()) {
                if (n.name().equals(name)) {
                    return n;
                }
            }
            return null;
        }
    }

    // 걷은 답 작성 node — 저장분이 이 이름을 든다. 답 문장을 쓰는 자리는 chat turn 의 Orchestrator 하나라 그 자리로 읽는다.
    private static final Map<String, Node> READ_AS = Map.of("RESPONDENT", Node.ORCHESTRATOR,
            "NODATA_RESPONDENT", Node.ORCHESTRATOR);
    private static final String RETIRED_ANALYTICS = "ANALYTICS";
    // quvi-data 의 개인 행 칸 폭 — DBMS 에 따라 byte 로 센다.
    static final int NODES_MAX_BYTES = 1000;

    /** quring 이 새로 만드는 사람 소유 줄의 자리 — Orchestrator 의 받는 node 전부. */
    static final String NEW_ITEM_AGENT_TYPES = Agent.ORCHESTRATOR.name();
    static final String NEW_ITEM_NODES = Node.ORCHESTRATOR.name();

    /** 읽은 자리. {@code nodes} 가 비었으면 적힌 적 없는 값을 채우기 전이거나 읽히는 이름이 없는 값이다. */
    record Scope(Set<Agent> agents, Set<Node> nodes) {

        /** quvi-data 의 {@code CustomContextScope#filled} — 적힌 적 없는 node 값은 그 agent 들의 받는 node 전부로 읽는다. */
        Scope filled() {
            if (!nodes.isEmpty()) {
                return this;
            }
            Set<Node> all = EnumSet.noneOf(Node.class);
            for (Node n : Node.values()) {
                if (n.consumes && agents.contains(n.agent)) {
                    all.add(n);
                }
            }
            return new Scope(agents, all);
        }

        /** 이 줄이 Orchestrator 실행의 ORCHESTRATOR node 에 실리는가. */
        boolean reachesOrchestrator() {
            return nodes.contains(Node.ORCHESTRATOR) && readsAt(Node.ORCHESTRATOR, Agent.ORCHESTRATOR).stream()
                    .anyMatch(agents::contains);
        }

        /** quvi-data 의 {@code CustomContextScope#overlaps} — 같은 node 에 둘 다 실리는 실행이 하나라도 있는가. */
        boolean overlaps(Scope other) {
            for (Node node : nodes) {
                if (!other.nodes.contains(node) || !node.consumes) {
                    continue;
                }
                for (Agent run : Agent.values()) {
                    Set<Agent> readers = readsAt(node, run);
                    if (readers.stream().anyMatch(agents::contains)
                            && readers.stream().anyMatch(other.agents::contains)) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    private CustomContextPlacement() {
    }

    /**
     * 저장된 두 칸을 quvi-data 가 읽는 대로 읽는다 — 빈 agent 는 NL2SQL, 은퇴한 ANALYTICS 는 BOT·UTILITY, 받는 node 가 없는 agent 는 다른
     * agent 와 함께면 버린다. node 는 모르는 이름을 버리고 답 작성 node 를 ORCHESTRATOR 로 읽는다. 적힌 적 없는 node 는 채워 읽는다.
     */
    static Scope read(String agentTypes, String nodes) {
        Scope scope = new Scope(agents(agentTypes), nodes(nodes));
        return unset(nodes) ? scope.filled() : scope;
    }

    /** 저장된 두 칸을 채우지 않고 읽는다 — commit 의 snapshot 은 저장 형태를 그대로 옮긴다. */
    static Scope readAsStored(String agentTypes, String nodes) {
        return new Scope(agents(agentTypes), nodes(nodes));
    }

    /** 이 줄이 quring 의 Orchestrator 에 실리는가. */
    public static boolean reachesOrchestrator(String agentTypes, String nodes) {
        return read(agentTypes, nodes).reachesOrchestrator();
    }

    static boolean unset(String stored) {
        return stored == null || stored.isBlank();
    }

    /** quvi-data 의 {@code CustomContextAgentTypes#format} — 선언 순서로 잇는다. */
    static String formatAgents(Set<Agent> agents) {
        Set<Agent> ordered = agents == null || agents.isEmpty() ? EnumSet.of(Agent.NL2SQL) : EnumSet.copyOf(agents);
        return ordered.stream().map(Enum::name).collect(Collectors.joining(","));
    }

    /** quvi-data 의 {@code CustomContextNodes#format}. */
    static String formatNodes(Set<Node> nodes) {
        if (nodes == null || nodes.isEmpty()) {
            return "";
        }
        return EnumSet.copyOf(nodes).stream().map(Enum::name).collect(Collectors.joining(","));
    }

    /**
     * quvi-data 의 {@code CustomContextNodes#portable} — snapshot 에 담는 node 값. 읽히는 이름이 없는데 적힌 값이면 글자 그대로 둔다: 빈
     * 값으로 담으면 되살릴 때 적힌 적 없는 값으로 읽혀 받는 node 전부에 실린다.
     */
    static String portableNodes(Set<Node> readable, String stored) {
        String names = formatNodes(readable);
        return names.isEmpty() && !unset(stored) ? stored.strip() : names;
    }

    /**
     * snapshot 의 두 값을 행에 쓸 글로 — quvi-data 의 되돌리기와 같다. 적힌 적 없는 node 는 받는 node 전부로 채우고, 읽히는 이름이 없는
     * 값은 글자 그대로 둔다.
     *
     * @return {@code [agent_types, nodes]}
     */
    static List<String> restored(String agentTypes, String nodes) {
        Scope scope = readAsStored(agentTypes, nodes);
        if (unset(nodes)) {
            Scope filled = scope.filled();
            return List.of(formatAgents(filled.agents()), formatNodes(filled.nodes()));
        }
        String written = scope.nodes().isEmpty() ? nodes.strip() : formatNodes(scope.nodes());
        return List.of(formatAgents(scope.agents()), written);
    }

    static boolean nodesFit(String nodes) {
        return nodes == null || nodes.getBytes(StandardCharsets.UTF_8).length <= NODES_MAX_BYTES;
    }

    // ORCHESTRATOR node 는 자기 agent 와 NL2SQL 의 항목을 읽는다 — quvi-data 의 CustomContextNodes#agentsReadBy(node, run).
    private static Set<Agent> readsAt(Node node, Agent run) {
        Set<Agent> out = EnumSet.noneOf(Agent.class);
        if (node.agent == run) {
            out.add(run);
            if (node == Node.ORCHESTRATOR) {
                out.add(Agent.NL2SQL);
            }
        }
        return out;
    }

    private static Set<Agent> agents(String stored) {
        Set<Agent> out = EnumSet.noneOf(Agent.class);
        if (stored != null) {
            for (String token : stored.split(",")) {
                String name = token.trim();
                if (RETIRED_ANALYTICS.equals(name)) {
                    out.add(Agent.BOT);
                    out.add(Agent.UTILITY);
                    continue;
                }
                for (Agent a : Agent.values()) {
                    if (a.name().equals(name)) {
                        out.add(a);
                    }
                }
            }
        }
        if (out.isEmpty()) {
            return EnumSet.of(Agent.NL2SQL);
        }
        // 받는 node 가 없는 agent 는 다른 agent 와 함께 읽힐 때 버린다 — 그것만 남으면 그대로 둔다(어디에도 안 실린다).
        Set<Agent> loadable = EnumSet.noneOf(Agent.class);
        for (Agent a : out) {
            if (consumesAny(a)) {
                loadable.add(a);
            }
        }
        return loadable.isEmpty() ? out : loadable;
    }

    private static boolean consumesAny(Agent agent) {
        for (Node n : Node.values()) {
            if (n.agent == agent && n.consumes) {
                return true;
            }
        }
        return false;
    }

    private static Set<Node> nodes(String stored) {
        Set<Node> out = EnumSet.noneOf(Node.class);
        if (unset(stored)) {
            return out;
        }
        for (String token : stored.split(",")) {
            String name = token.trim();
            Node node = READ_AS.containsKey(name) ? READ_AS.get(name) : Node.byStoredName(name);
            if (node != null) {
                out.add(node);
            }
        }
        return out;
    }
}
