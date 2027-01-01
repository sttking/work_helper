package com.daquv.quvi.migration.boot;

import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextAgentTypes;
import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * universe 소유 custom context의 agentTypes 를 version 행의 text_store 칸에서 Universe 단위
 * 저장소({@link ContextScopeService})로 한 번 옮긴다. Universe 마다 키가 없을 때만 돈다.
 *
 * <p><b>active main 의 값만 옮긴다.</b> merge 안 된 Branch 에서만 고친 값은 버린다 — 새 모델에서는
 * 그 값이 설 자리(version 별 값)가 없다. 옛 칸은 지우지 않는다: 아무도 읽지 않고, 그 행이 지워질 때
 * 같이 지워진다. 개인 소유는 제자리(자기 행)라 옮길 것이 없다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CustomContextScopeMigration implements ApplicationRunner {

    private final UniverseRepository universeRepository;
    private final SlVersionQueryService versionQueryService;
    private final ContextScopeService contextScopeService;
    private final AgentCustomContextRepository agentCustomContextRepository;
    private final TextStoreService textStoreService;

    @Override
    public void run(ApplicationArguments args) {
        for (Universe universe : universeRepository.findAll()) {
            migrate(universe.getUniverseId());
        }
    }

    /** 멱등 — 키가 이미 있으면(빈 map 이어도) 건너뛴다. */
    @Transactional
    public void migrate(Long universeId) {
        if (contextScopeService.legacyExists(ContextScopeKind.CUSTOM_CONTEXT, universeId)) {
            return;
        }
        LayerVersion main = versionQueryService.findMainVersion(universeId).orElse(null);
        if (main == null) {
            return;
        }
        List<AgentCustomContext> items = agentCustomContextRepository
                .findByVersionIdAndOwnerTypeOrderByPriorityAscIdAsc(
                        main.getVersionId(), AgentCustomContextOwnerType.UNIVERSE);
        Map<String, String> onRow = items.isEmpty() ? Map.of()
                : textStoreService.readBatch(TextStoreEntityType.AGENT_CUSTOM_CONTEXT,
                        items.stream().map(i -> String.valueOf(i.getId())).toList(),
                        CustomContextAgentTypes.FIELD);
        Map<String, Set<AgentType>> scopes = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (AgentCustomContext item : items) {
            String stored = onRow.get(String.valueOf(item.getId()));
            // 칸이 비어 있던 항목은 적지 않는다 — 키가 없으면 기본값으로 읽히고, 그것이 옛 뜻과 같다.
            if (stored != null && !stored.isBlank()) {
                scopes.put(item.getTitle(), CustomContextAgentTypes.parse(stored));
            }
        }
        contextScopeService.legacyReplaceAll(ContextScopeKind.CUSTOM_CONTEXT, universeId, scopes);
        log.info("[ContextScope] migrated CUSTOM_CONTEXT: universeId={} names={}", universeId, scopes.size());
    }
}
