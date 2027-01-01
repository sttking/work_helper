package com.daquv.quvi.service.agent;

import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.dto.tool.ResponseFormatDto;
import com.daquv.quvi.dto.tool.ToolDefinition;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.dto.context.Prompt;
import com.daquv.quvi.dto.context.ResponseFormat;
import com.daquv.quvi.dto.context.Tool;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.service.mcp.McpToolService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.prompt.PromptService;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import com.daquv.quvi.service.responseformat.ResponseFormatService;
import com.daquv.quvi.service.tool.NativeToolDefaults;
import com.daquv.quvi.service.tool.ToolService;
import com.daquv.quvi.util.JsonMappers;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

@Slf4j
@Component
@RequiredArgsConstructor
public class NodeConfigResolver {

    private static final ObjectMapper OBJECT_MAPPER = JsonMappers.DEFAULT;

    private final NodeConfigRepository nodeConfigRepository;
    private final LayerVersionRepository layerVersionRepository;
    private final DefaultNodeConfigSeeder defaultNodeConfigSeeder;
    private final PromptService promptService;
    private final ToolService toolService;
    private final ResponseFormatService responseFormatService;
    private final McpToolService mcpToolService;
    private final ContextVersionResolver versionResolver;
    private final WiringVersioning wiringVersioning;
    private final ToolTuningService toolTuningService;
    private final NativeToolDefaults nativeToolDefaults;

    private final ConcurrentHashMap<String, List<AgentStepConfig>> resolveCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Object> resolving = new ConcurrentHashMap<>();
    // evict 마다 오른다 — resolve 가 시작한 뒤 evict 가 지나갔으면 그 결과를 캐시에 두지 않는다.
    private final AtomicLong evictions = new AtomicLong();

    /**
     * @param versionId 그 version 의 배선을 그대로 읽는다 — main commit 이든 Branch 든. {@code null} 이면 그 범위의 active
     *                  main. <b>행위자로 정하지 않는다</b> — 이 경로는 SecurityContext 가 없는 풀 스레드에서도
     *                  돌고, 범위는 이미 손에 있다.
     */
    public List<AgentStepConfig> resolve(Long universeId, Long versionId) {
        return resolve(universeId, versionId, null);
    }

    /**
     * @param agentScope null 이면 전 node. 지정하면 그 agent type 에 속한 node 만 resolve 한다 —
     *        호출자가 어차피 버릴 node 의 prompt / tool / response_format 을 <b>조회조차 하지 않기</b>
     *        위한 것이다 (MCP forward 는 tool call 마다 이 경로를 타면서 한 표면의 node 만 쓴다).
     *        좁혀 받은 결과를 범위 밖 AgentType 의 실행기 조립에 쓰면 안 된다 — 빠진 node 가
     *        "설정에 없는 node"와 구분되지 않아 required 는 throw, optional 은 silent skip 이 된다.
     */
    public List<AgentStepConfig> resolve(Long universeId, Long versionId, Set<AgentType> agentScope) {
        return resolve(universeId, versionId, agentScope, true);
    }

    /**
     * @param toolTuning false 면 Branch 여도 Tool Tuning 설명을 입히지 않고 제품 소유 설명 그대로 둔다.
     */
    public List<AgentStepConfig> resolve(Long universeId, Long versionId, Set<AgentType> agentScope,
                                            boolean toolTuning) {
        return resolve(universeId, versionId, agentScope, toolTuning, true);
    }

    /**
     * 화면이 배선을 그리려고 읽는 {@link #resolve(Long, Long)} — 풀리지 않은 prompt·도구를 WARN 이 아니라 DEBUG 로 남긴다.
     * 화면은 그것을 이미 표시하고, 같은 화면을 열 때마다 WARN 이 쌓이면 실행이 실제로 도구를 떨군 줄과 구분되지 않는다.
     */
    public List<AgentStepConfig> resolveForView(Long universeId, Long versionId) {
        return resolve(universeId, versionId, null, true, false);
    }

    private List<AgentStepConfig> resolve(Long universeId, Long versionId, Set<AgentType> agentScope,
                                             boolean toolTuning, boolean warnUnresolved) {
        if (universeId == null) {
            throw new IllegalStateException("배선을 읽을 Universe 가 정해지지 않았습니다.");
        }
        // 지금의 active main 만 캐싱한다 — 캐시 키가 실제 versionId 라 main 이 advance 하면 자연히 새 항목이 된다.
        // 넘겨받은 versionId 를 지금의 main 으로 바꿔 읽으면 안 된다 — 지난 main commit 에 pin 된 실행(merge 가 끼어든
        // Eval Run)이나 진입에서 main 을 이미 푼 turn 이 SL 과 다른 main 의 배선·context 를 받는다.
        // 캐시는 agentScope 와 무관하게 전량 1건이고 좁힘은 캐시된 전량을 거른다 — scope 별로 키를
        // 쪼개면 evict 대상만 늘고, hit 시점에는 아낄 조회가 없다.
        Long mainVersionId = versionResolver.mainOf(universeId);
        if (versionId != null && !versionId.equals(mainVersionId)) {
            return doResolve(universeId, versionId, agentScope, toolTuning, warnUnresolved);
        }
        // 캐시는 main 만 든다 — main 에는 Tool Tuning 이 닿지 않으므로 toolTuning 으로 키를 나누지 않는다.
        String cacheKey = cacheKey(universeId, mainVersionId);
        // 읽기 전용 트랜잭션은 복구를 저장하지 못한다(doResolve) — 그 결과를 캐시하면 저장 안 된 기본값이 굳어, 쓸 수 있는
        // 다음 resolve 도 캐시에 맞아 끝내 저장하지 않는다. 그래서 거기서는 캐시를 읽기만 한다.
        List<AgentStepConfig> all = resolveCache.get(cacheKey);
        if (all == null) {
            all = TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                    ? doResolve(universeId, mainVersionId, null, true, warnUnresolved)
                    : resolveAndCache(universeId, mainVersionId, cacheKey);
        }
        if (agentScope == null) {
            return all;
        }
        return all.stream()
                .filter(s -> inScope(s.getNodeType(), agentScope))
                .collect(Collectors.toList());
    }

    public List<AgentStepConfig> resolve(Long universeId) {
        return resolve(universeId, null, null);
    }

    // why: map 의 computeIfAbsent 안에서 풀면 시드·복구 쓰기와 DB 대기 내내 bin 이 잠겨, 같은 bin 의 다른 Universe 는 이미
    // 캐시된 항목조차 기다린다. 잠금은 그 Universe 하나에만 건다.
    // 캐시에 드는 결과는 누가 채웠든 실행이 받는 것이라 WARN 으로 남긴다 — 캐시가 서는 한 번뿐이다.
    private List<AgentStepConfig> resolveAndCache(Long universeId, Long mainVersionId, String cacheKey) {
        synchronized (lockOf(universeId)) {
            List<AgentStepConfig> cached = resolveCache.get(cacheKey);
            if (cached != null) {
                return cached;
            }
            long generation = evictions.get();
            List<AgentStepConfig> resolved = doResolve(universeId, mainVersionId, null, true, true);
            publishWhenCommitted(cacheKey, resolved, generation);
            return resolved;
        }
    }

    // why: 시드·복구는 호출자 트랜잭션에 쓰인다 — commit 전에 캐시에 넣으면 rollback 뒤에도 저장 안 된 행으로 지은 배선이 남고,
    // 다음 resolve 는 캐시에 맞아 그 행을 끝내 저장하지 않는다.
    private void publishWhenCommitted(String cacheKey, List<AgentStepConfig> resolved, long generation) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            publish(cacheKey, resolved, generation);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                publish(cacheKey, resolved, generation);
            }
        });
    }

    // trap: 넣은 뒤에 evict 를 다시 본다 — 넣기 전에만 보면 그 사이 지나간 evict 를 놓쳐, 그 전에 읽은 옛 배선이 남는다.
    // evict 는 세대를 먼저 올리고 비우므로 둘 중 하나가 반드시 지운다.
    private void publish(String cacheKey, List<AgentStepConfig> resolved, long generation) {
        resolveCache.putIfAbsent(cacheKey, resolved);
        if (evictions.get() != generation) {
            resolveCache.remove(cacheKey, resolved);
        }
    }

    private Object lockOf(Long universeId) {
        return resolving.computeIfAbsent(universeId, unused -> new Object());
    }

    private static boolean inScope(NodeType nodeType, Set<AgentType> agentScope) {
        if (agentScope == null) return true;
        return agentScope.stream().anyMatch(nodeType::allowedIn);
    }

    private List<AgentStepConfig> doResolve(Long universeId, Long versionId, Set<AgentType> agentScope,
                                               boolean toolTuning, boolean warnUnresolved) {
        // PR 이 열렸거나 병합·닫힌 version 은 고정된 사본이다 — 아래 복구를 거기 저장하면 승인자가 검토한 것과 다른
        // 것이 반영된다. 복구는 이 resolve 의 메모리에서만 서고, 그 version 의 카탈로그도 고정이라 매번 같은 값이 된다.
        // 읽기 전용 트랜잭션 안에서도 그렇다 — 저장하면 그 호출이 sequence 에서 깨진다(non-optional node 를
        // 더한 뒤 읽기 전용 화면이 첫 resolve 를 맡으면 500). 복구는 메모리에서만 서고, 쓸 수 있는 다음 resolve 가 저장한다.
        boolean persist = writable(versionId) && !TransactionSynchronizationManager.isCurrentTransactionReadOnly();
        List<NodeConfig> configs = load(universeId, versionId);
        if (!persist) {
            configs = configs.stream().map(NodeConfig::unsavedCopy).collect(Collectors.toCollection(ArrayList::new));
        }
        // 시드도 복구와 같은 카탈로그로 짓는다 — node 마다 prompt·tool 을 다시 물으면 쓰기가 막힌 빈 version 에서는
        // resolve 마다 그 조회가 되풀이된다.
        Catalog catalog = new Catalog(versionId);
        if (configs.isEmpty() && !persist) {
            configs = defaultNodeConfigSeeder.buildDefaults(universeId, versionId, catalog.tools(), catalog.prompts());
        } else if (configs.isEmpty()) {
            try {
                configs = defaultNodeConfigSeeder.seedIfAbsent(universeId, versionId,
                        catalog.tools(), catalog.prompts());
            } catch (DataIntegrityViolationException race) {
                // 동시 첫-resolve race: 다른 thread 가 (version, node_type) 시드 완료 → 재조회
                configs = load(universeId, versionId);
            }
        }
        if (configs.isEmpty()) {
            throw new IllegalStateException(
                    "NodeConfig가 없습니다: universeId=" + universeId + ", versionId=" + versionId);
        }

        // 복구도 범위 안 node 에만 건다 — 범위 밖 node 의 카탈로그를 묻지 않게. 범위 밖 행의 복구는 전량 resolve 가 저장한다.
        for (NodeType nt : SYSTEM_MANAGED_TOOL_NODES) {
            if (!inScope(nt, agentScope)) continue;
            ensureSystemManagedToolConfig(universeId, configs, nt, catalog, persist);
        }
        backfillMissingNonOptional(universeId, configs, agentScope, catalog, persist);

        List<NodeConfig> targets = configs.stream()
                .filter(nc -> inScope(nc.getNodeType(), agentScope))
                .collect(Collectors.toList());
        healUnwiredPrompts(targets, catalog, persist);
        if (targets.isEmpty()) {
            return List.of();
        }

        ContextBundle bundle = loadContextBundle(targets, catalog, toolTuning, warnUnresolved);

        return targets.stream()
                .map(nc -> buildStepConfig(nc, bundle))
                .collect(Collectors.toList());
    }

    /**
     * node 하나를 그 배선으로 푼다 — 저장하지 않고, 시드·치유도 하지 않는다. 편집 창이 "이 node 가 받는 것" 을
     * 보여 주는 길이라 실행({@link #resolve})과 같은 {@link #buildStepConfig} 를 타되, 풀리지 않은 prompt·도구는
     * {@link #resolveForView} 처럼 DEBUG 로 남긴다.
     *
     * @param nc 저장된 행이거나 아직 저장하지 않은 draft. {@code versionId} 는 호출자가 이미 편 값이어야 한다
     */
    public AgentStepConfig resolveOne(NodeConfig nc, Long versionId) {
        return buildStepConfig(nc, loadContextBundle(List.of(nc), new Catalog(versionId), true, false));
    }

    /**
     * 실행 resolve 가 그 행에 거는 복구(시스템 관리 node 의 기본 도구 보충, 두 프롬프트가 다 빈 배선의 치유)를 <b>저장하지 않고</b>
     * 건 사본 — "이 node 가 받는 것" 을 보여 주는 읽기가 실행과 같은 배선을 보이게. 저장된 행은 바꾸지 않는다.
     */
    public NodeConfig repairedForRead(Long universeId, Long versionId, NodeConfig stored) {
        List<NodeConfig> one = new ArrayList<>(List.of(stored.unsavedCopy()));
        Catalog catalog = new Catalog(versionId);
        if (SYSTEM_MANAGED_TOOL_NODES.contains(stored.getNodeType())) {
            ensureSystemManagedToolConfig(universeId, one, stored.getNodeType(), catalog, false);
        }
        healUnwiredPrompts(one, catalog, false);
        return one.get(0);
    }

    /**
     * 이 resolve 가 참조할 prompt / tool / response_format 을 scope 단위로 <b>한 번에</b> 읽어둔 스냅샷.
     *
     * <p>node 마다 이름으로 개별 조회하면 node 수 × (prompt 2 + response_format 1) + tool 수 만큼 쿼리가
     * 나간다 — node 12개·tool 28개 기준 100건이 넘고, branch scope 는 캐시를 타지 않아 매 호출 그대로
     * 물린다. 종류별 scope 조회 3번 + prompt content 배치 1번으로 접는다. Tool Tuning 설명도 version 당 한 번 읽는다 —
     * tool 마다 물으면 tool 수만큼 text_store 를 다시 읽는다.
     */
    private record ContextBundle(
            Long versionId,
            Map<String, Prompt> promptsByKey,
            Map<Long, String> promptContents,
            Map<String, Tool> toolsByName,
            Map<String, String> tunedDescriptions,
            Map<String, ResponseFormat> formatsByName,
            boolean warnUnresolved) {}

    /**
     * 한 resolve 가 종류별로 한 번만 읽는 version 카탈로그 — 시드·복구(기본 도구 보충·backfill·배선 치유)와
     * {@link ContextBundle} 가 같은 읽기를 나눠 쓴다. 한 resolve 안에서만 쓴다 — 넘겨 쓰면 그새 바뀐 카탈로그를 못 본다.
     */
    private final class Catalog {
        private final Long versionId;
        private List<Tool> tools;
        private List<Prompt> prompts;

        Catalog(Long versionId) {
            this.versionId = versionId;
        }

        List<Tool> tools() {
            if (tools == null) tools = toolService.findActiveByScope(versionId);
            return tools;
        }

        List<Prompt> prompts() {
            if (prompts == null) prompts = promptService.findActiveByScope(versionId);
            return prompts;
        }
    }

    private ContextBundle loadContextBundle(List<NodeConfig> configs, Catalog catalog, boolean toolTuning,
                                            boolean warnUnresolved) {
        Long versionId = catalog.versionId;
        Map<String, Prompt> promptsByKey = new HashMap<>();
        for (Prompt p : catalog.prompts()) {
            promptsByKey.putIfAbsent(promptKey(p.getPromptName(), p.getDescription()), p);
        }

        // content 는 실제로 참조된 prompt 만 읽는다 — scope 전량을 읽으면 안 쓸 text_store 까지 끌어온다.
        List<Prompt> referenced = new ArrayList<>();
        for (NodeConfig nc : configs) {
            collectReferenced(referenced, promptsByKey, nc.getContextName(), nc.getSystemPromptDescription());
            collectReferenced(referenced, promptsByKey, nc.getContextName(), nc.getUserPromptDescription());
        }

        Map<String, Tool> toolsByName = new HashMap<>();
        for (Tool t : catalog.tools()) {
            toolsByName.putIfAbsent(t.getToolName(), t);
        }

        Map<String, ResponseFormat> formatsByName = new HashMap<>();
        for (ResponseFormat rf : responseFormatService.findActiveByScope(versionId)) {
            formatsByName.putIfAbsent(rf.getFormatName(), rf);
        }

        return new ContextBundle(versionId, promptsByKey, promptService.readContents(referenced), toolsByName,
                toolTuning ? toolTuningService.descriptionsOf(versionId) : Map.of(), formatsByName, warnUnresolved);
    }

    private static void collectReferenced(List<Prompt> sink, Map<String, Prompt> promptsByKey,
                                          String contextName, String description) {
        if (contextName == null || contextName.isBlank() || description == null) return;
        Prompt p = lookup(promptsByKey, contextName, description);
        if (p != null) sink.add(p);
    }

    /**
     * 표준 이름({@code seed - …})이 이 version 에 없으면 예약어 이전 이름의 같은 표준 prompt 를 읽는다. 배선이
     * version 축에 오르기 전에 찍힌 옛 커밋은 기동이 옮긴 배선(새 이름)과 옛 prompt 이름을 함께 든다.
     */
    private static Prompt lookup(Map<String, Prompt> promptsByKey, String contextName, String description) {
        Prompt p = promptsByKey.get(promptKey(contextName, description));
        String legacy = p == null ? SeedOwnership.legacyDescriptionOf(description) : null;
        return legacy == null ? p : promptsByKey.get(promptKey(contextName, legacy));
    }

    /** NUL(0x00) 구분자 — prompt name / description 어디에도 못 들어가는 문자라야 키가 안 겹친다. */
    private static String promptKey(String promptName, String description) {
        return promptName + '\0' + description;
    }

    /**
     * 마이그레이션/시드 이후 enum 에 추가된 non-optional node 는 기존(비어있지 않은) setting 에
     * 부재한다 — DefaultNodeConfigSeeder 는 0건 setting 에만 동작하므로. 첫 resolve 시 누락분을
     * lazy back-fill 해 self-heal 한다. optional node(SCHEMA_LINKING/LABEL 등)는 opt-in 의미 보존을
     * 위해 제외. tool-calling node 는 default tool 까지 채운다.
     *
     * <p>'present-but-empty-tools' 재프로비전은 {@link #ensureSystemManagedToolConfig} 가 별도 담당.
     * 본 메서드는 '완전 부재' 만 보정한다.</p>
     */
    private void backfillMissingNonOptional(Long universeId, List<NodeConfig> configs,
                                            Set<AgentType> agentScope, Catalog catalog, boolean persist) {
        Long versionId = catalog.versionId;
        EnumSet<NodeType> present = configs.stream()
                .map(NodeConfig::getNodeType)
                .collect(Collectors.toCollection(() -> EnumSet.noneOf(NodeType.class)));
        try {
            for (NodeType nt : NodeType.values()) {
                if (nt.isOptional() || present.contains(nt) || !inScope(nt, agentScope)) continue;
                NodeConfig nc = defaultNodeConfigSeeder.buildDefault(universeId, nt, versionId,
                        catalog.tools(), catalog.prompts());
                if (!persist) {
                    configs.add(nc);
                    continue;
                }
                nodeConfigRepository.save(nc);
                configs.add(nc);
                log.info("{} NodeConfig back-fill (universeId={}, versionId={})", nt, universeId, versionId);
            }
        } catch (DataIntegrityViolationException race) {
            // 동시 첫-resolve race: 다른 thread 가 (version, node_type) 시드 → 재조회로 수렴
            configs.clear();
            configs.addAll(load(universeId, versionId));
        }
    }

    /**
     * 코드가 tool 셋을 정의하는 system-managed 에이전트 node 들. 운영자가 tool 링크를 고르는 게 아니라
     * 코드가 도구를 추가하므로, 기존 node 의 누락 링크를 매 resolve 마다 union 으로 메워야 한다.
     */
    private static final List<NodeType> SYSTEM_MANAGED_TOOL_NODES =
            List.of(NodeType.PROSPECTOR);

    /**
     * system-managed node 의 tool 프로비전. 완전 부재(node 생성)뿐 아니라 <b>이미 존재하는 node 에
     * 나중에 추가된 default tool 누락분</b>까지 union 으로 self-heal 한다.
     *
     * <p>이 union 은 <b>추가 전용</b>이다 — {@code merged} 는 {@code current} 로 시작하고 아무것도 빼지
     * 않는다. 그러므로 tool 을 전역 DEACTIVE 해도 <b>아직 안 들어간</b> node 에만 안 붙을 뿐, 이미 이름이
     * 박힌 node 에서는 빠지지 않는다. 박힌 이름을 떼는 것은 은퇴 경로
     * ({@code ToolManagementService.deleteTool}) 소관이다. 결과가 바뀔 때만 저장(멱등 —
     * write churn 없음).</p>
     */
    private void ensureSystemManagedToolConfig(Long universeId, List<NodeConfig> configs,
                                               NodeType nodeType, Catalog catalog, boolean persist) {
        Long versionId = catalog.versionId;
        NodeConfig existing = configs.stream()
                .filter(nc -> nc.getNodeType() == nodeType)
                .findFirst().orElse(null);

        List<String> defaults = defaultNodeConfigSeeder.defaultToolNames(nodeType, catalog.tools());
        if (existing == null) {
            NodeConfig lib = defaultNodeConfigSeeder.buildDefault(universeId, nodeType, versionId,
                    catalog.tools(), catalog.prompts());
            configs.add(lib);
            if (!persist) return;
            try {
                nodeConfigRepository.save(lib);
            } catch (DataIntegrityViolationException race) {
                // 동시 첫-resolve race: 다른 resolve 가 같은 (version, node_type) 행을 먼저 만들었다 → 재조회로 수렴
                configs.clear();
                configs.addAll(load(universeId, versionId));
                return;
            }
            log.info("{} NodeConfig 자동 생성 (universeId={}, tools={})", nodeType, universeId, defaults.size());
            return;
        }

        // 존재하는 node: default tool 중 누락분을 union 으로 채운다(기존 링크 보존).
        List<String> current = existing.getToolNameList() != null
                ? existing.getToolNameList() : List.of();
        List<String> merged = new ArrayList<>(current);
        for (String t : defaults) {
            if (!merged.contains(t)) merged.add(t);
        }
        if (!merged.equals(current)) {
            existing.setToolNameList(merged);
            if (!persist) return;
            nodeConfigRepository.save(existing);
            log.info("{} NodeConfig tool reconcile (universeId={}, {}→{}개)",
                    nodeType, universeId, current.size(), merged.size());
        }
    }

    private AgentStepConfig buildStepConfig(NodeConfig nc, ContextBundle bundle) {
        NodeType nodeType = nc.getNodeType();

        String sysPromptContent = resolveContent(bundle, nc.getContextName(), nc.getSystemPromptDescription());
        String userPromptContent = resolveContent(bundle, nc.getContextName(), nc.getUserPromptDescription());

        boolean toolCallingNode = nodeType.isToolCalling();
        List<ToolDefinition> toolDefs = loadToolDefinitions(nc, bundle);
        // tool-calling node 는 response format 을 쓰지 않는다 — 찾지도 않아야 "없다"는 경고가 안 난다.
        ResponseFormatDto respFmt = toolCallingNode ? null : buildResponseFormat(nc, bundle);
        NodeOverride nodeOverride = NodeOverrideJson.parse(nc);

        return AgentStepConfig.builder()
                .nodeType(nodeType)
                .nodeAlias(nodeType.name())
                .promptContent(userPromptContent)
                .systemPromptContent(sysPromptContent)
                .systemPromptDescription(nc.getSystemPromptDescription())
                .toolDefinitions(toolCallingNode ? toolDefs : null)
                .responseFormat(respFmt)
                .nodeOverride(nodeOverride)
                .build();
    }

    private String resolveContent(ContextBundle bundle, String contextName, String description) {
        if (contextName == null || contextName.isBlank()) return null;

        // description 이 비어 있으면 운영자가 아직 안 고른 것이다 — 카탈로그에 없는 것과 다르다.
        if (description == null) return null;

        Prompt prompt = lookup(bundle.promptsByKey(), contextName, description);
        if (prompt == null) {
            logUnresolved(bundle, "Prompt not found: name={}, description={}, scope={}",
                    contextName, description, bundle.versionId());
            return null;
        }
        String content = bundle.promptContents().get(prompt.getPromptId());
        if (content == null || content.isEmpty()) {
            logUnresolved(bundle, "Prompt content empty: name={}, description={}, scope={}",
                    contextName, description, bundle.versionId());
            return null;
        }
        return content;
    }

    private static void logUnresolved(ContextBundle bundle, String format, Object... args) {
        if (bundle.warnUnresolved()) {
            log.warn(format, args);
        } else {
            log.debug(format, args);
        }
    }

    /**
     * 도구가 없으면 null 이 아니라 빈 목록이다 — 이름이 없을 때와 이름이 하나도 해석되지 않을 때가 같다. 그 node 의 필수 도구는
     * 배선에 없어도 싣는다 — 저장하지 않으므로 고정된 version(PR·병합된 main 커밋)도 받는다.
     */
    private List<ToolDefinition> loadToolDefinitions(NodeConfig nc, ContextBundle bundle) {
        return nativeToolDefaults.withRequired(nc.getNodeType(), nc.getToolNameList(), bundle.toolsByName().keySet())
                .stream()
                .map(name -> resolveToolDefinition(name, bundle))
                .filter(td -> td != null)
                .collect(Collectors.toList());
    }

    private ToolDefinition resolveToolDefinition(String toolName, ContextBundle bundle) {
        Tool tool = (toolName == null || toolName.isBlank()) ? null : bundle.toolsByName().get(toolName);
        if (tool == null) {
            // native Tool 에 없으면 MCP 도구로 fallback. MCP 도구 스펙은 quvi_tool 에 복사하지
            // 않고 registry(tools/list 캐시)가 정본이므로 여기서 해석한다.
            Optional<ToolDefinition> mcpDef = mcpToolService.resolveDefinition(toolName);
            if (mcpDef.isPresent()) {
                return mcpDef.get();
            }
            logUnresolved(bundle, "Tool not found in scope (native+mcp): versionId={}, name={}",
                    bundle.versionId(), toolName);
            return null;
        }
        // Branch 의 Tool Tuning 이 설명을 덮는다 — 제품 소유 행은 그대로고, main 커밋은 읽히지 않는다. parameters 는 핸들러와
        // 묶여 있어 덮지 않는다.
        String description = bundle.tunedDescriptions().getOrDefault(tool.getToolName(), tool.getDescription());
        return ToolDefinition.builder()
                .name(tool.getToolName())
                .description(description)
                .parameters(ToolService.parameterSchema(tool.getToolName(), tool.getParameters()))
                .build();
    }

    private ResponseFormatDto buildResponseFormat(NodeConfig nc, ContextBundle bundle) {
        String rfName = nc.getContextName();
        ResponseFormat rf = (rfName == null || rfName.isBlank()) ? null : bundle.formatsByName().get(rfName);
        if (rf == null) {
            // contextName 은 프롬프트 이름이자 response format 이름이지만 response format 은 몇 node 만
            // 갖는다 — 없는 것이 보통이라 경고가 아니다.
            if (rfName != null && !rfName.isBlank()) {
                log.debug("ResponseFormat not in scope: versionId={}, name={}", bundle.versionId(), rfName);
            }
            return null;
        }
        try {
            Map<String, Object> schemaMap = OBJECT_MAPPER.readValue(
                    rf.getSchema(), new TypeReference<Map<String, Object>>() {});
            return ResponseFormatDto.builder()
                    .name(rf.getFormatName())
                    .schema(schemaMap)
                    .build();
        } catch (JsonProcessingException e) {
            log.error("ResponseFormat schema JSON 파싱 실패: name={}, error={}",
                    rf.getFormatName(), e.getMessage());
            return null;
        }
    }

    /** 그 Universe 의 main 캐시를 비운다 — 캐시는 main 만 든다. */
    public void evictCache(Long universeId) {
        if (universeId == null) {
            return;
        }
        String prefix = keyPrefix(universeId);
        evictions.incrementAndGet();
        resolveCache.keySet().removeIf(k -> k.startsWith(prefix));
    }

    private static String cacheKey(Long universeId, Long mainVersionId) {
        return keyPrefix(universeId) + mainVersionId;
    }

    private static String keyPrefix(Long universeId) {
        return "u" + universeId + ":";
    }

    /**
     * 그 version 의 배선 행들. 편집 화면이 <b>런타임과 같은 행</b>을 보게 하는 자리다.
     *
     * @param versionId non-null — 호출자가 이미 편 값(branch 거나 active main)
     */
    public List<NodeConfig> configsOf(Long universeId, Long versionId) {
        return load(universeId, versionId);
    }

    public Optional<NodeConfig> configOf(Long universeId, Long versionId, NodeType nodeType) {
        return configsOf(universeId, versionId).stream().filter(nc -> nc.getNodeType() == nodeType).findFirst();
    }

    /** 그 version 에서 그 node 를 끈다. */
    public void deleteConfig(Long versionId, NodeType nodeType) {
        nodeConfigRepository.deleteByVersionIdAndNodeType(versionId, nodeType);
    }

    /** 그 node 를 켠다 — 새 행은 그 version 을 달고 태어난다(미저장). 프롬프트 배선은 그 version 의 카탈로그에서 고른다. */
    public NodeConfig newConfig(Long universeId, Long versionId, NodeType nodeType) {
        // 필수 node 는 행이 없는 동안 실행이 backfill 로 기본 도구까지 받는다 — 같은 행으로 태어나야 행이 없을 때의 읽기가
        // 실행과 같고, 저장된 뒤에도 그 node 가 기본 도구를 잃지 않는다(행이 있으면 backfill 은 다시 걸리지 않는다).
        if (!nodeType.isOptional() && nodeType.isToolCalling()) {
            Catalog catalog = new Catalog(versionId);
            return defaultNodeConfigSeeder.buildDefault(universeId, nodeType, versionId,
                    catalog.tools(), catalog.prompts());
        }
        return defaultNodeConfigSeeder.buildDefault(universeId, nodeType, versionId);
    }

    /**
     * system·user description 이 둘 다 비어 있는 행에 기본 배선을 적는다. 둘 다 빈 행은 어느 node 에서도
     * 도는 설정이 아니라(프롬프트 빌더가 예외를 던진다) 운영자의 선택으로 볼 수 없다. 한쪽이라도 적혀
     * 있으면 손대지 않는다. 시드가 배선을 비운 채 만든 옛 행도 되살린다.
     */
    private void healUnwiredPrompts(List<NodeConfig> configs, Catalog catalog, boolean persist) {
        for (NodeConfig nc : configs) {
            if (!DefaultPromptWiring.isUnwired(nc)) continue;
            if (defaultNodeConfigSeeder.wireDefaultPrompts(nc, catalog.prompts()) && persist) {
                nodeConfigRepository.save(nc);
                log.info("{} NodeConfig prompt wiring healed (versionId={}, system={}, user={})",
                        nc.getNodeType(), nc.getVersionId(),
                        nc.getSystemPromptDescription(), nc.getUserPromptDescription());
            }
        }
    }

    /** 배선을 고쳐 저장해도 되는 version 인가 — active main 과 살아 있는 Branch. */
    private boolean writable(Long versionId) {
        return layerVersionRepository.findById(versionId)
                .map(v -> v.getStatus() == LayerVersionStatus.ACTIVE)
                .orElse(false);
    }

    // 옛 Universe 단위 행이 남아 있으면 먼저 version 으로 옮긴다 — 기동이 옮기지만, 그 사이에 선 행(옛 배포가
    // 남긴 import·테스트 픽스처)도 같은 길로 수렴하게.
    private List<NodeConfig> load(Long universeId, Long versionId) {
        if (versionId == null) {
            throw new IllegalStateException("배선을 읽을 version 이 정해지지 않았습니다: universeId=" + universeId);
        }
        if (TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            // 읽기 전용 트랜잭션에 이행이 합류하면 그 flush 를 PostgreSQL·Oracle 이 거절한다(H2 는 통과시켜 테스트가 못 본다).
            // 옮긴 뒤의 행을 메모리에만 세우고, 쓸 수 있는 다음 읽기가 옮긴다.
            List<NodeConfig> rows = new ArrayList<>(nodeConfigRepository.findByVersionId(versionId));
            rows.addAll(wiringVersioning.legacyNodesFor(universeId, versionId, rows));
            return rows;
        }
        wiringVersioning.migrateLegacyNodes(universeId);
        return new ArrayList<>(nodeConfigRepository.findByVersionId(versionId));
    }

    /**
     * main scope resolve 캐시 전체 wipe.
     *
     * @return 비운 엔트리 수. idempotent 재호출이나 "아직 아무도 resolve 한 적 없는" 상태면 0 —
     *         무효화 실패가 아니다. 호출자(특히 {@code AgentConfigCacheInvalidator})
     *         가 이 값을 로그로 남겨 "이벤트가 안 왔다"와 "비울 게 없었다"를 구분하는 용도.
     */
    public int evictAllCache() {
        evictions.incrementAndGet();
        int cleared = resolveCache.size();
        resolveCache.clear();
        return cleared;
    }
}
