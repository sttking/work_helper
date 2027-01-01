package com.daquv.quvi.migration.boot;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextNodes;
import com.daquv.quvi.service.agentcustomcontext.CustomContextAgentTypes;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScopes;
import com.daquv.quvi.util.Utf8Text;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 개인 소유 custom context 의 실릴 agent·node 를 text_store(AGENT_CUSTOM_CONTEXT, agentTypes·nodes) 칸에서 그 행의 컬럼으로 한 번
 * 옮기고 옛 칸을 지운다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>컬럼에 이미 값이 있는 행은 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 값이다. universe 소유 행의 옛 agentTypes 칸은
 * 건드리지 않는다 — 그 값은 version 의 배선으로 이미 옮겨 갔고 그 이행({@link CustomContextScopeMigration})만 읽는다. 컬럼보다 긴 칸은
 * 옮기지 않고 옛 칸에 남기며, 실릴 node 에 {@link StartupCorrections#UNMOVED} 를 적어 어디에도 실리지 않게 한다 — 비워 두면 빈 실릴
 * node 채우기가 받는 node 전부로 채운다.
 *
 * <p>함정: 빈 실릴 node 를 채우는 {@link CustomContextNodesBackfill#fillPersonal} 보다 먼저 돌아야 한다 — 그것은 이 표시가 없으면
 * 돌지 않는다.
 */
@Slf4j
@Component
@Order(35)
@RequiredArgsConstructor
public class CustomContextPlacementColumnsMigration implements ApplicationRunner {

    static final String MARKER_ID = "custom-context-placement-columns";

    private final TextStoreService textStoreService;
    private final AgentCustomContextRepository repository;
    private final StartupCorrections startupCorrections;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[CustomContextPlacementColumns] 개인 소유 custom context {}건의 실릴 자리를 행의 컬럼으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 그 사이 개인 소유 항목은 실릴 node 가 비어 어디에도 실리지 않는다.
            log.error("[CustomContextPlacementColumns] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 옮긴 값·지운 칸·끝 표시가 함께 되돌려져야 한다. */
    int migrate() {
        List<AgentCustomContext> items = repository.findByOwnerTypeAndVersionIdIsNull(AgentCustomContextOwnerType.USER);
        int moved = 0;
        if (!items.isEmpty()) {
            List<String> ids = items.stream().map(i -> String.valueOf(i.getId())).toList();
            Map<String, String> types = textStoreService.readBatch(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, ids,
                    CustomContextAgentTypes.FIELD);
            Map<String, String> nodes = textStoreService.readBatch(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, ids,
                    CustomContextNodes.FIELD);
            for (AgentCustomContext item : items) {
                String id = String.valueOf(item.getId());
                if (!types.containsKey(id) && !nodes.containsKey(id)) {
                    continue;
                }
                String oldTypes = strippedOrNull(types.get(id));
                String oldNodes = strippedOrNull(nodes.get(id));
                if (Utf8Text.exceedsBytes(oldTypes, CustomContextScopes.AGENT_TYPES_MAX_BYTES)
                        || Utf8Text.exceedsBytes(oldNodes, CustomContextScopes.NODES_MAX_BYTES)) {
                    log.warn("[CustomContextPlacementColumns] custom context id={} 의 실릴 자리가 칸보다 길어 옮기지 못함 — 옛 칸을"
                            + " 남기고, 다시 저장할 때까지 어디에도 싣지 않는다", id);
                    if (item.getStoredAgentTypes() == null && item.getStoredNodes() == null) {
                        repository.place(item.getId(), null, StartupCorrections.UNMOVED);
                    }
                    continue;
                }
                String storedTypes = item.getStoredAgentTypes() != null ? item.getStoredAgentTypes() : oldTypes;
                String storedNodes = item.getStoredNodes() != null ? item.getStoredNodes() : oldNodes;
                if (!Objects.equals(storedTypes, item.getStoredAgentTypes())
                        || !Objects.equals(storedNodes, item.getStoredNodes())) {
                    repository.place(item.getId(), storedTypes, storedNodes);
                    moved++;
                }
                textStoreService.deleteByField(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, id, CustomContextAgentTypes.FIELD);
                textStoreService.deleteByField(TextStoreEntityType.AGENT_CUSTOM_CONTEXT, id, CustomContextNodes.FIELD);
            }
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    private static String strippedOrNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
