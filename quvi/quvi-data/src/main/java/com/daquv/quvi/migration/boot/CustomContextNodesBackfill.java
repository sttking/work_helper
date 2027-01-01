package com.daquv.quvi.migration.boot;

import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextNodes;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScope;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScopes;
import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.agent.ContextScopeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * custom memory·skill 의 비어 있는 실릴 node 를, 그 agent 에서 지금 custom context 를 받는 node 전부로 한 번 채워 적는다.
 * 빈 값이 "node 전부" 이던 시절의 항목이 대상이라 실리는 자리는 바뀌지 않고, 채운 뒤에는 저장된 빈 값이 남지 않는다.
 *
 * <p>universe 소유는 그 Universe 의 version 전부(active main·Branch·지난 main)에 쓴다 — 되돌리기가 지난 version 의 배선을
 * 그대로 옮겨 오므로 지난 version 에 빈 값이 남으면 되돌리기로 되살아난다. 제품이 채우는 기본값이라 사람의 편집이 아니고,
 * active main 에도 직접 쓴다.
 *
 * <p>함정: 옛 저장 자리의 배선을 version 으로 옮기는 이행보다 <b>뒤에</b> 불러야 한다 — 그 이행은 그 종류가 이미 적힌
 * version 을 건너뛰므로, 먼저 채우면 옮겨 와야 할 옛 값을 영영 못 옮긴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CustomContextNodesBackfill {

    // Universe 마다 끝 표시가 따로 선다 — 이름 뒤에 universeId 를 붙인다. Universe 해체가 forget 으로 걷는다.
    private static final String MARKER_PREFIX = "custom-context-nodes-filled:";
    // 지난 배포가 옛 Universe 단위 저장소에 남긴 끝 표시 — 만나면 표시만 옮기고 지운다.
    private static final TextStoreEntityType LEGACY_MARKER_STORE = TextStoreEntityType.CONTEXT_SCOPE;
    static final String LEGACY_MARKER_FIELD = "customContextNodesFilled";

    private final LayerVersionRepository layerVersionRepository;
    private final AgentCustomContextRepository agentCustomContextRepository;
    private final CustomContextScopes scopes;
    private final ContextScopeService contextScopeService;
    private final TextStoreService textStoreService;
    private final StartupCorrections startupCorrections;

    static String markerId(Long universeId) {
        return MARKER_PREFIX + universeId;
    }

    /** 멱등 — 끝난 Universe 는 version 을 다시 훑지 않는다. 그 뒤 생기는 version 은 채워진 version 에서 갈라진다. */
    @Transactional
    public void fillUniverse(Long universeId) {
        String markerId = markerId(universeId);
        if (startupCorrections.done(markerId)) {
            return;
        }
        String key = String.valueOf(universeId);
        if (textStoreService.exists(LEGACY_MARKER_STORE, key, LEGACY_MARKER_FIELD)) {
            startupCorrections.markDone(markerId);
            textStoreService.deleteByField(LEGACY_MARKER_STORE, key, LEGACY_MARKER_FIELD);
            return;
        }
        int filled = 0;
        for (LayerVersion version : layerVersionRepository.findByUniverseIdOrderByVersionDesc(universeId)) {
            List<AgentCustomContext> items = agentCustomContextRepository
                    .findByVersionIdAndOwnerTypeOrderByPriorityAscIdAsc(
                            version.getVersionId(), AgentCustomContextOwnerType.UNIVERSE);
            if (items.isEmpty()) {
                continue;
            }
            Map<Long, CustomContextScope> byId = scopes.byId(items);
            Map<String, Set<String>> stored = contextScopeService.names(
                    ContextScopeKind.CUSTOM_CONTEXT_NODES, version.getVersionId());
            Map<String, List<String>> fills = new LinkedHashMap<>();
            for (AgentCustomContext item : items) {
                CustomContextScope scope = byId.get(item.getId());
                Set<String> names = stored.get(item.getTitle());
                if (needsFill(scope, names == null || names.isEmpty())) {
                    // node 만 적는다 — agentTypes 키가 없는 항목에 기본값을 명시 값으로 박지 않는다.
                    fills.put(item.getTitle(), scope.filled().nodes().stream().map(Enum::name).toList());
                }
            }
            contextScopeService.setNamesAll(ContextScopeKind.CUSTOM_CONTEXT_NODES, version.getVersionId(), fills);
            filled += fills.size();
        }
        startupCorrections.markDone(markerId);
        log.info("[CustomContextNodes] universeId={} 빈 실릴 node {}건을 채웠다", universeId, filled);
    }

    @Transactional
    public void forgetUniverse(Long universeId) {
        startupCorrections.forget(markerId(universeId));
    }

    /**
     * 개인 소유는 version 밖의 자기 행이라 Universe 와 무관하게 한 번에 훑는다. 행 수가 작아 표시 없이 매번 본다.
     *
     * <p>함정: 옛 text_store 칸을 행의 컬럼으로 옮기는 {@link CustomContextPlacementColumnsMigration} 이 끝나기 전에는 돌지 않는다 —
     * 옮기기 전의 컬럼은 모두 비어 있어 적힌 값까지 채우게 되고, 채운 값이 서면 옮기기가 그 행을 건너뛴다.
     */
    @Transactional
    public void fillPersonal() {
        if (!startupCorrections.done(CustomContextPlacementColumnsMigration.MARKER_ID)) {
            log.warn("[CustomContextNodes] 개인 소유의 실릴 자리를 아직 옮기지 못해 빈 실릴 node 채우기를 건너뛴다");
            return;
        }
        List<AgentCustomContext> items = agentCustomContextRepository
                .findByOwnerTypeAndVersionIdIsNull(AgentCustomContextOwnerType.USER);
        if (items.isEmpty()) {
            return;
        }
        Map<Long, CustomContextScope> byId = scopes.byId(items);
        int filled = 0;
        for (AgentCustomContext item : items) {
            CustomContextScope scope = byId.get(item.getId());
            if (needsFill(scope, CustomContextNodes.unset(item.getStoredNodes()))) {
                scopes.set(item, scope.filled());
                filled++;
            }
        }
        if (filled > 0) {
            log.info("[CustomContextNodes] 개인 소유 빈 실릴 node {}건을 채웠다", filled);
        }
    }

    // 받는 node 가 하나도 없는 agent 만 고른 항목은 채울 값이 없다 — 빈 값으로 두어도 옛 뜻(실릴 곳 없음)과 같다.
    // 적힌 값이 있는데 읽히는 node 가 없는 항목(코드가 걷은 node 만 고른 것)은 채우지 않는다 — 채우면 어디에도 안 실리던
    // 항목이 그 agent 의 node 전부에 실린다. 개인 소유는 매 기동 훑으므로 이 구분이 없으면 다음 기동에 바로 그렇게 된다.
    private static boolean needsFill(CustomContextScope scope, boolean unset) {
        return unset && !scope.filled().nodes().isEmpty();
    }
}
