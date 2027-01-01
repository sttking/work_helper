package com.daquv.quvi.service.agentcustomcontext;

import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.util.Utf8Text;
import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.agent.ContextScopeService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * custom context 의 실릴 자리({@code agentTypes}·{@code nodes})가 사는 곳.
 *
 * <p>universe 소유는 그 항목이 사는 version 에 하나이고 이름(title)이 키다({@link ContextScopeService}) — 배선이라
 * node 배선과 같이 branch 에서 고치고 PR 로 main 에 오른다. 개인 소유는 행 자체가 version 밖이라 자기 행의
 * 컬럼에 둔다.
 *
 * <p>함정: universe 쪽 키가 이름이라 <b>이름을 바꾸는 경로는 {@link #carry} 를, 지우는 경로는 {@link #remove} 를
 * 불러야 한다</b> — 안 부르면 새 이름이 기본값으로 돌아가고, 지운 항목의 키는 행 없이 남아 merge 와 fork 를 탄다.
 */
@Component
@RequiredArgsConstructor
public class CustomContextScopes {

    // 행의 컬럼 크기 — DBMS 에 따라 byte 로 센다. agentTypes 는 enum 이름을 이은 것이라 넘지 않는다.
    public static final int AGENT_TYPES_MAX_BYTES = 100;
    public static final int NODES_MAX_BYTES = 1000;

    private final ContextScopeService contextScopeService;
    private final AgentCustomContextRepository repository;
    private final VersionWriteGuard versionWriteGuard;

    public CustomContextScope of(AgentCustomContext item) {
        return byId(List.of(item)).get(item.getId());
    }

    /** id → 실릴 자리. 적힌 것이 없는 항목은 기본값으로 채워 돌려준다 — 빠지는 id 가 없다. */
    public Map<Long, CustomContextScope> byId(List<AgentCustomContext> items) {
        Map<Long, CustomContextScope> out = new HashMap<>();
        if (items.isEmpty()) {
            return out;
        }
        // 한 호출의 universe 항목은 보통 한 version 의 것이지만, 그렇다고 가정하지는 않는다.
        Map<Long, Map<String, Set<AgentType>>> typesByVersion = new HashMap<>();
        Map<Long, Map<String, Set<String>>> nodesByVersion = new HashMap<>();
        for (AgentCustomContext item : items) {
            if (!isUniverse(item)) {
                out.put(item.getId(), new CustomContextScope(
                        CustomContextAgentTypes.parse(item.getStoredAgentTypes()),
                        CustomContextNodes.parse(item.getStoredNodes())));
                continue;
            }
            Long versionId = item.getVersionId();
            Set<AgentType> types = typesByVersion
                    .computeIfAbsent(versionId, v -> contextScopeService.scopes(ContextScopeKind.CUSTOM_CONTEXT, v))
                    .get(item.getTitle());
            Set<String> nodes = nodesByVersion
                    .computeIfAbsent(versionId, v -> contextScopeService.names(ContextScopeKind.CUSTOM_CONTEXT_NODES, v))
                    .get(item.getTitle());
            out.put(item.getId(), new CustomContextScope(
                    types == null || types.isEmpty() ? CustomContextAgentTypes.defaults() : types,
                    nodes == null ? null : CustomContextNodes.parse(String.join(",", nodes))));
        }
        return out;
    }

    /**
     * 두 값을 함께 적는다. universe 소유는 그 항목의 version 이 branch 여야 한다 — active main 은 거절이다.
     *
     * @param scope 의 agentTypes 와 nodes 는 비어 있지 않아야 한다 — 빈 집합의 거부는 호출자 소관이다
     */
    public void set(AgentCustomContext item, CustomContextScope scope) {
        if (isUniverse(item)) {
            versionWriteGuard.rejectIfNotWritable(item.getVersionId());
            setForVersion(item.getVersionId(), item.getTitle(), scope);
        } else {
            placeOnRow(item, scope, CustomContextNodes.format(scope.nodes()));
        }
    }

    /**
     * id → 저장된 실릴 node 값 그대로(읽지 못하는 이름 포함, {@code ,} 로 이음). 적힌 적 없는 항목은 빠진다 — 읽은 값만으로는
     * 적혔는데 읽히는 이름이 없는 값과 적힌 적 없는 값이 둘 다 비어 구분되지 않는다.
     */
    public Map<Long, String> storedNodes(List<AgentCustomContext> items) {
        Map<Long, String> out = new HashMap<>();
        Map<Long, Map<String, Set<String>>> byVersion = new HashMap<>();
        for (AgentCustomContext item : items) {
            if (!isUniverse(item)) {
                if (!CustomContextNodes.unset(item.getStoredNodes())) {
                    out.put(item.getId(), item.getStoredNodes());
                }
                continue;
            }
            Set<String> names = byVersion
                    .computeIfAbsent(item.getVersionId(),
                            v -> contextScopeService.names(ContextScopeKind.CUSTOM_CONTEXT_NODES, v))
                    .get(item.getTitle());
            if (names != null && !names.isEmpty()) {
                out.put(item.getId(), String.join(",", names));
            }
        }
        return out;
    }

    /**
     * {@link #set} 과 같되, {@code scope} 의 node 가 비고 {@code stored} 가 적힌 값이면(은퇴한 node 뿐) node 는 그 글자 그대로
     * 적는다 — 빈 값으로 쓰면 적힌 적 없는 값과 구분되지 않아 다음 채우기가 받는 node 전부로 채운다.
     *
     * @param stored 저장 형태의 실릴 node 값({@link #storedNodes}·export 의 {@code nodes}). {@code null} 이면 {@link #set} 과 같다
     */
    public void setKeeping(AgentCustomContext item, CustomContextScope scope, String stored) {
        if (isUniverse(item)) {
            versionWriteGuard.rejectIfNotWritable(item.getVersionId());
            setForVersionKeeping(item.getVersionId(), item.getTitle(), scope, stored);
        } else if (keepsStored(scope, stored)) {
            placeOnRow(item, scope, stored.strip());
        } else {
            set(item, scope);
        }
    }

    /** agent 만 바꾼다 — node 는 적힌 그대로다. @param types 비어 있지 않아야 한다 */
    public void set(AgentCustomContext item, Set<AgentType> types) {
        set(item, of(item).withAgentTypes(types));
    }

    /** node 만 바꾼다. @param nodes 비어 있지 않아야 한다 */
    public void setNodes(AgentCustomContext item, Set<NodeType> nodes) {
        set(item, of(item).withNodes(nodes));
    }

    /**
     * 이름을 바꾸기 <b>전에</b> 부른다 — 지금 이름의 값을 새 이름에 옮긴다({@link #setKeeping} 처럼). 옛 키는 그 version 에서 지운다:
     * main 은 자기 version 의 키를 따로 들어 merge 전까지 옛 이름으로 읽는다. 개인 소유는 행 id 에 붙어 있어 할 일이 없다.
     */
    public void carry(AgentCustomContext item, String newTitle) {
        if (isUniverse(item)) {
            Long versionId = item.getVersionId();
            setForVersionKeeping(versionId, newTitle, of(item), storedNodes(List.of(item)).get(item.getId()));
            if (!newTitle.equalsIgnoreCase(item.getTitle())) {
                contextScopeService.remove(ContextScopeKind.CUSTOM_CONTEXT, versionId, item.getTitle());
                contextScopeService.remove(ContextScopeKind.CUSTOM_CONTEXT_NODES, versionId, item.getTitle());
            }
        }
    }

    /** 항목을 지울 때 부른다 — universe 소유는 그 version 의 키를 지운다. 개인 소유는 행의 컬럼이라 할 일이 없다. */
    public void remove(AgentCustomContext item) {
        if (isUniverse(item)) {
            contextScopeService.remove(ContextScopeKind.CUSTOM_CONTEXT, item.getVersionId(), item.getTitle());
            contextScopeService.remove(ContextScopeKind.CUSTOM_CONTEXT_NODES, item.getVersionId(), item.getTitle());
        }
    }

    public void setForVersion(Long versionId, String title, CustomContextScope scope) {
        contextScopeService.set(ContextScopeKind.CUSTOM_CONTEXT, versionId, title, scope.agentTypes());
        contextScopeService.setNames(ContextScopeKind.CUSTOM_CONTEXT_NODES, versionId, title,
                scope.nodes().stream().map(Enum::name).toList());
    }

    private void setForVersionKeeping(Long versionId, String title, CustomContextScope scope, String stored) {
        if (!keepsStored(scope, stored)) {
            setForVersion(versionId, title, scope);
            return;
        }
        contextScopeService.set(ContextScopeKind.CUSTOM_CONTEXT, versionId, title, scope.agentTypes());
        contextScopeService.setNames(ContextScopeKind.CUSTOM_CONTEXT_NODES, versionId, title,
                Arrays.stream(stored.split(",")).map(String::trim).filter(n -> !n.isEmpty()).toList());
    }

    // 읽히는 이름이 없는 값은 받은 글자 그대로 남기므로(import 파일의 값) 컬럼보다 길 수 있다 — 쓰기 전에 거절한다.
    private void placeOnRow(AgentCustomContext item, CustomContextScope scope, String nodes) {
        if (Utf8Text.exceedsBytes(nodes, NODES_MAX_BYTES)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "'" + item.getTitle() + "' 이(가) 실릴 node 목록이 너무 깁니다. 읽을 수 없는 node 이름을 지워 주세요.");
        }
        String types = CustomContextAgentTypes.format(scope.agentTypes());
        repository.place(item.getId(), types, nodes);
        item.place(types, nodes);
    }

    private static boolean keepsStored(CustomContextScope scope, String stored) {
        return scope.nodes().isEmpty() && !CustomContextNodes.unset(stored);
    }

    private static boolean isUniverse(AgentCustomContext item) {
        return item.getOwnerType() == AgentCustomContextOwnerType.UNIVERSE;
    }
}
