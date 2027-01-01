package com.daquv.quvi.service.agentcustomcontext;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.AgentCustomContextRepository;

import lombok.RequiredArgsConstructor;

/**
 * Semantic Context — Universe 소유이고 NL2SQL 의 SQL_AGENT 에 실제로 실리는 custom context. 그 판정은
 * {@link #isItem(AgentCustomContext, CustomContextScope)} 하나다 — 인용 검사·rename cascade·화면 목록이 모두 이것을 쓴다.
 * {@code [[이름]]} 인용이 가리킬 수 있는 것은 그 가운데 Skill 뿐이다({@link #isCitable(AgentCustomContext)}).
 *
 * <p>켜짐은 보지 않는다: 꺼진 Skill 도 인용이 가리킬 수 있는 대상이다.
 */
@Component
@RequiredArgsConstructor
public class SemanticContexts {

    private final AgentCustomContextRepository repository;
    private final CustomContextScopes scopes;

    // 실행이 읽는 그대로 본다 — agent(빈 값은 NL2SQL)와 배선의 node 이름을 읽은 결과(effectiveNodes). 하나만 보면
    // 실리지 않는 항목을 Semantic Context 라 부르게 된다.
    public static boolean isItem(AgentCustomContext item, CustomContextScope scope) {
        return item != null && isItem(item.getOwnerType(), scope);
    }

    /** 아직 행이 없는 것(import 가 실어 온 항목)을 같은 판정으로 잰다. */
    public static boolean isItem(AgentCustomContextOwnerType ownerType, CustomContextScope scope) {
        return scope != null && ownerType == AgentCustomContextOwnerType.UNIVERSE
                && scope.effectiveNodes().contains(NodeType.SQL_AGENT);
    }

    @Transactional(readOnly = true)
    public boolean isItem(AgentCustomContext item) {
        return item != null && item.getOwnerType() == AgentCustomContextOwnerType.UNIVERSE
                && isItem(item, scopes.of(item));
    }

    // memory 의 이름은 prompt 에 닿지 않고(이름은 Skill 목록과 실린 Skill 의 머리에만 선다) agent 가 memory 를 고르거나
    // 불러올 수도 없다 — [[memory 이름]] 은 agent 에게 할 일을 주지 못한다. Skill 이름이면 Skill 을 부를 수 있다.
    public static boolean isCitableKind(AgentCustomContextKind kind) {
        return kind == AgentCustomContextKind.SKILL;
    }

    @Transactional(readOnly = true)
    public boolean isCitable(AgentCustomContext item) {
        return item != null && isCitableKind(item.getKind()) && isItem(item);
    }

    /** 우선순위·등록 순. 실리는 자리({@code agentTypes}·{@code nodes})를 채워 돌려준다. */
    @Transactional(readOnly = true)
    public List<AgentCustomContext> list(Long versionId) {
        if (versionId == null) {
            return List.of();
        }
        List<AgentCustomContext> universe = repository.findByVersionIdAndOwnerTypeOrderByPriorityAscIdAsc(
                versionId, AgentCustomContextOwnerType.UNIVERSE);
        Map<Long, CustomContextScope> byId = scopes.byId(universe);
        List<AgentCustomContext> out = new ArrayList<>();
        for (AgentCustomContext item : universe) {
            CustomContextScope scope = byId.get(item.getId());
            if (isItem(item, scope)) {
                item.setAgentTypes(scope.agentTypes());
                item.setNodes(scope.nodes());
                out.add(item);
            }
        }
        return out;
    }

    /** 인용이 가리킬 수 있는 항목(Skill)의 이름. */
    public List<String> citableTitles(Long versionId) {
        return list(versionId).stream().filter(i -> isCitableKind(i.getKind())).map(AgentCustomContext::getTitle).toList();
    }

    /** 인용이 가리킬 수 없는 항목(memory)의 이름 — 그 이름을 인용한 경고가 memory 는 인용할 수 없다고 말하려고 쓴다. */
    public Set<String> memoryTitles(Long versionId) {
        return list(versionId).stream().filter(i -> !isCitableKind(i.getKind())).map(AgentCustomContext::getTitle)
                .collect(Collectors.toSet());
    }
}
