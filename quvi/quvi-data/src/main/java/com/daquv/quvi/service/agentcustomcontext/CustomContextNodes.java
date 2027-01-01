package com.daquv.quvi.service.agentcustomcontext;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.daquv.quvi.agent.common.prompt.AbstractPromptBuilder;
import com.daquv.quvi.agent.common.prompt.PromptType;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;

/**
 * custom context 항목이 실릴 node — 저장된 값(개인 소유는 행의 {@code nodes} 컬럼, universe 소유는 version 의 배선)의 읽고 쓰는 형태.
 *
 * <p><b>빈 값은 어디에도 실리지 않는다 — "node 전부" 가 아니다.</b> 등록·수정은 빈 값을 거부한다. node 축이 생기기
 * 전의 항목은 비어 있었고 node 를 가리지 않고 실렸다 — 그 저장분은 기동 이행이 그 agent 의 주입 자리가 있는 node
 * 전부로 한 번 채운다.
 *
 * <p>저장 형태는 enum 선언 순서로 이은 {@code SCHEMA_LINKING,SQL_AGENT} 다.
 */
public final class CustomContextNodes {

    // 옛 text_store(AGENT_CUSTOM_CONTEXT) 칸의 fieldName — 옮기기 전 배포에 남은 키라 바꾸지 않는다.
    public static final String FIELD = "nodes";

    // 걷은 답 작성 node 의 이름 — 저장분은 이 이름을 문자열로 든다. 답 문장을 쓰는 자리는 chat turn 의 ORCHESTRATOR 하나라,
    // 그 node 를 고른 항목의 지시("숫자는 정수로")가 말없이 빠지지 않게 ORCHESTRATOR 로 읽는다.
    private static final Map<String, NodeType> READ_AS = Map.of(
            "RESPONDENT", NodeType.ORCHESTRATOR,
            "NODATA_RESPONDENT", NodeType.ORCHESTRATOR);

    // ORCHESTRATOR 는 NL2SQL 의 node 가 아니지만(자기 AgentType 이다) chat turn 의 답을 쓴다 — 답 작성 node 를 고른 NL2SQL
    // 항목과, 그 node 가 NL2SQL 에 있던 때 ORCHESTRATOR 를 고른 항목을 함께 읽는다.
    private static final Map<NodeType, Set<AgentType>> ALSO_READS = Map.of(
            NodeType.ORCHESTRATOR, Set.of(AgentType.NL2SQL));

    private CustomContextNodes() {
    }

    /** 이 node 의 prompt 가 항목을 읽어 오는 agent — 자기가 속한 agent 와, 그 밖에 따로 읽는 agent. */
    public static Set<AgentType> agentsReadBy(NodeType node) {
        Set<AgentType> out = EnumSet.noneOf(AgentType.class);
        for (AgentType pt : AgentType.values()) {
            if (node.allowedIn(pt)) {
                out.add(pt);
            }
        }
        out.addAll(ALSO_READS.getOrDefault(node, Set.of()));
        return out;
    }

    /** {@code run} 실행의 {@code node} 자리가 항목을 읽어 오는 agent. 그 node 가 그 실행에 없으면 비어 있다. */
    public static Set<AgentType> agentsReadBy(NodeType node, AgentType run) {
        Set<AgentType> out = EnumSet.noneOf(AgentType.class);
        if (node.allowedIn(run)) {
            out.add(run);
            out.addAll(ALSO_READS.getOrDefault(node, Set.of()));
        }
        return out;
    }

    public static Set<NodeType> none() {
        return EnumSet.noneOf(NodeType.class);
    }

    /**
     * 읽지 못하는 이름은 버린다 — 모르는 이름 때문에 항목이 엉뚱한 node 에 실리면 안 된다. 버린 끝에 비면 그 항목은 어디에도
     * 실리지 않는다. 값이 아예 없는 것({@link #unset})과 다르다.
     */
    public static Set<NodeType> parse(String stored) {
        return parse(stored, NodeType::byStoredName);
    }

    /** {@link #parse} 와 같되 import file 의 값이다 — 지난 버전이 내보낸 node 의 옛 이름도 읽는다. */
    public static Set<NodeType> parseExported(String exported) {
        return parse(exported, NodeType::byExportedName);
    }

    private static Set<NodeType> parse(String stored, Function<String, NodeType> byName) {
        Set<NodeType> out = none();
        if (unset(stored)) {
            return out;
        }
        for (String token : stored.split(",")) {
            String name = token.trim();
            NodeType node = READ_AS.containsKey(name) ? READ_AS.get(name) : byName.apply(name);
            if (node != null) {
                out.add(node);
            }
        }
        return out;
    }

    /** 실릴 node 가 적힌 적 없는 값인가 — node 축이 생기기 전의 저장분이다. 적혔는데 읽히는 이름이 없는 값은 아니다. */
    public static boolean unset(String stored) {
        return stored == null || stored.isBlank();
    }

    public static String format(Set<NodeType> nodes) {
        if (nodes == null || nodes.isEmpty()) {
            return "";
        }
        return EnumSet.copyOf(nodes).stream().map(Enum::name).collect(Collectors.joining(","));
    }

    /**
     * 내보내거나 snapshot 에 담는 값 — 읽히는 node 가 있으면 그 이름들, 적혔는데 읽히는 이름이 없으면(은퇴한 node 뿐) 저장된
     * 글자 그대로다. 읽히는 이름만 남기면 그 값이 빈 값이 되고, 되살릴 때 적힌 적 없는 값으로 읽혀 받는 node 전부로 채워진다 —
     * 어디에도 안 실리던 항목이 전부에 실린다.
     */
    public static String portable(Set<NodeType> readable, String stored) {
        String names = format(readable);
        return names.isEmpty() && !unset(stored) ? stored.strip() : names;
    }

    /**
     * 그 agent 에서 custom context 를 받는 node — 그 agent 에 속하고 prompt type 이 {@code custom_context} 를
     * 선언한 것. node 를 이름으로 적지 않는다: 받는 node 가 늘면 이 집합이 따라 는다.
     */
    public static Set<NodeType> consuming(AgentType agentType) {
        Set<NodeType> out = none();
        for (NodeType node : NodeType.values()) {
            if (node.allowedIn(agentType) && consumes(node)) {
                out.add(node);
            }
        }
        return out;
    }

    /** 여러 agent 의 받는 node 를 합친 것 — node 를 묻지 않는 창구가 "그 agent 의 받는 node 전부" 를 값으로 적을 때 쓴다. */
    public static Set<NodeType> consuming(Set<AgentType> agentTypes) {
        Set<NodeType> out = none();
        for (AgentType pt : agentTypes) {
            out.addAll(consuming(pt));
        }
        return out;
    }

    /**
     * 실릴 node 로 {@code chosen} 을 고른 항목이 {@code node} 의 prompt 에 실리는가. 항목은 목록에 한 번만 있으므로
     * 여러 node 로 받아도 한 번 실린다.
     *
     * @param chosen {@code null} 이면 자리를 정하지 않은 것이라 모든 node 에 실린다
     * @param node   {@code null} 이면(대응 node 없는 prompt) 실린다
     */
    public static boolean loadsAt(Set<NodeType> chosen, NodeType node) {
        return node == null || chosen == null || chosen.contains(node);
    }

    /** 이 node 의 prompt type 이 주입 자리를 선언하는가. 선언이 없는 node 는 본문에 토큰이 있어도 치환되지 않는다. */
    public static boolean consumes(NodeType node) {
        return AbstractPromptBuilder.declaresCustomContext(PromptType.fromPromptName(node.getDefaultContextName()));
    }

    /** prompt type 에 대응하는 node. 대응하는 node 가 없는 일회성 호출용 prompt 는 {@code null}. */
    public static NodeType nodeOf(PromptType promptType) {
        if (promptType == null) {
            return null;
        }
        for (NodeType node : NodeType.values()) {
            if (node.getDefaultContextName().equals(promptType.getPromptName())) {
                return node;
            }
        }
        return null;
    }
}
