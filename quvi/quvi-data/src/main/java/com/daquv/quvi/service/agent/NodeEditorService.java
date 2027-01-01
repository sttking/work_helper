package com.daquv.quvi.service.agent;

import com.daquv.quvi.agent.common.prompt.PromptType;
import com.daquv.quvi.agent.common.tool.NodeToolHandlers;
import com.daquv.quvi.agent.common.tool.ToolDeferral;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.dto.context.Tool;
import com.daquv.quvi.dto.tool.ToolDefinition;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.repository.DecisionHeadRepository;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScope;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScopes;
import com.daquv.quvi.service.mcp.McpToolEntry;
import com.daquv.quvi.service.mcp.McpToolService;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.notification.NotificationGate;
import com.daquv.quvi.service.prompt.PromptService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.tool.NativeToolDefaults;
import com.daquv.quvi.agent.common.tool.StandingTools;
import com.daquv.quvi.service.tool.ToolService;
import com.daquv.quvi.service.toolpolicy.ToolPolicyService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * node 배선 편집기가 무엇을 보이고 무엇을 고를 수 있는가, 그리고 고른 것이 실재하는가.
 *
 * <p>{@link NodeConfigEditService} 와 갈라 둔다 — 저쪽은 저장과 캐시 무효화를 소유하고, 이쪽은
 * 선택지 조립과 검증을 소유한다.
 *
 * <p>이 판정이 채널 밖(코어)에 있는 이유는 {@link NodeToolRefLegibility} 와 같다: 콘솔과 화면이
 * 같은 사실을 같은 말로 말해야 한다. 그리고 검증이 화면 쪽에 있으면 창구가 늘 때마다 유효성이
 * 갈린다.
 */
@Slf4j
@Service
public class NodeEditorService {

    private final NodeConfigEditService nodeConfigEditService;
    private final NodeConfigResolver nodeConfigResolver;
    private final PromptService promptService;
    private final ToolService toolService;
    private final McpToolService mcpToolService;
    private final NodeToolRefLegibility toolRefLegibility;
    private final ToolPolicyService toolPolicyService;
    private final ContextVersionResolver contextVersionResolver;
    private final NativeToolDefaults nativeToolDefaults;
    private final AgentCustomContextRepository agentCustomContextRepository;
    private final CustomContextScopes customContextScopes;
    private final DecisionHeadRepository decisionHeadRepository;
    private final NotificationGate notificationGate;

    private final boolean mcpServerEnabled;

    public NodeEditorService(NodeConfigEditService nodeConfigEditService,
                             NodeConfigResolver nodeConfigResolver,
                             PromptService promptService,
                             ToolService toolService,
                             McpToolService mcpToolService,
                             NodeToolRefLegibility toolRefLegibility,
                             ToolPolicyService toolPolicyService,
                             ContextVersionResolver contextVersionResolver,
                             NativeToolDefaults nativeToolDefaults,
                             AgentCustomContextRepository agentCustomContextRepository,
                             CustomContextScopes customContextScopes,
                             DecisionHeadRepository decisionHeadRepository,
                             NotificationGate notificationGate,
                             @Value("${" + McpServer.PROPERTY_ENABLED + ":false}") boolean mcpServerEnabled) {
        this.nodeConfigEditService = nodeConfigEditService;
        this.nodeConfigResolver = nodeConfigResolver;
        this.promptService = promptService;
        this.toolService = toolService;
        this.mcpToolService = mcpToolService;
        this.toolRefLegibility = toolRefLegibility;
        this.toolPolicyService = toolPolicyService;
        this.contextVersionResolver = contextVersionResolver;
        this.nativeToolDefaults = nativeToolDefaults;
        this.agentCustomContextRepository = agentCustomContextRepository;
        this.customContextScopes = customContextScopes;
        this.decisionHeadRepository = decisionHeadRepository;
        this.notificationGate = notificationGate;
        this.mcpServerEnabled = mcpServerEnabled;
    }

    /**
     * 계약: 이 표면의 versionId 는 <b>범위의</b> main 으로 편다 — 행위자의 것이 아니다. 쓰기에서 편 main 은
     * 쓰기 게이트가 거절한다 — 배선은 branch 에서만 고친다.
     *
     * <p>함정: {@code null} 을 그대로 흘리면 배선(범위 기준)과 프롬프트 카탈로그(행위자 기준)가
     * 서로 다른 version 에서 온다. 여러 범위를 오가는 System Admin 에게 그 둘은 아예 다른 Universe 의
     * 것이 되고, 목록은 "걸린 프롬프트가 카탈로그에 없다" 를 전부에 대고 말하게 된다.
     */
    private Long pinnedVersion(Long universeId, Long versionId) {
        return versionId != null ? versionId : contextVersionResolver.mainOf(universeId);
    }

    // ── 읽기 ──

    /**
     * 이 범위의 node 전량을 Agent 별로 묶어 실행 순서대로.
     *
     * <p>꺼진 optional node 도 실린다 — 저장된 행만 실으면 그 node 를 켜는 자리가 화면에 없어진다.
     */
    public List<NodeAgentGroup> groups(Long universeId, Long requestedVersionId) {
        Long versionId = pinnedVersion(universeId, requestedVersionId);
        // 아직 한 번도 resolve 되지 않은 범위는 행이 0건이다 — 그대로 그리면 required node 까지
        // 전부 꺼진 것으로 보인다. 배선의 lazy 시드는 resolve 가 소유한다.
        // 푼 본문은 주입 자리 판정에 쓴다 — 실행과 node 카드가 보는 본문과 같다.
        Map<NodeType, AgentStepConfig> resolved = new EnumMap<>(NodeType.class);
        for (AgentStepConfig step : nodeConfigResolver.resolveForView(universeId, versionId)) {
            resolved.put(step.getNodeType(), step);
        }

        Map<NodeType, NodeConfig> saved = new EnumMap<>(NodeType.class);
        for (NodeConfig nc : nodeConfigEditService.configsOf(universeId, versionId)) {
            saved.put(nc.getNodeType(), nc);
        }
        Set<String> activeNative = toolRefLegibility.activeNativeToolNames(versionId);
        Map<String, List<String>> descriptionCache = new HashMap<>();
        // 켜진 universe 소유 custom context 와 그 실릴 agent — 목록 전체에 1회. node 마다 부르면 왕복이 node 수만큼이다.
        List<AgentCustomContext> custom = agentCustomContextRepository
                .findByVersionIdAndOwnerTypeOrderByPriorityAscIdAsc(versionId, AgentCustomContextOwnerType.UNIVERSE)
                .stream().filter(AgentCustomContext::isActive).toList();
        Map<Long, CustomContextScope> customScopes = customContextScopes.byId(custom);

        List<NodeAgentGroup> out = new ArrayList<>();
        for (AgentType pt : AgentType.values()) {
            List<NodeRowView> rows = new ArrayList<>();
            for (NodeType nt : NodeOrder.nodesInOrder(pt)) {
                rows.add(row(nt, saved.get(nt), activeNative, versionId, descriptionCache,
                        customLoad(nt, saved.get(nt), resolved.get(nt), customScopes)));
            }
            out.add(new NodeAgentGroup(pt, pt.getDescription(), rows));
        }
        return out;
    }

    private static NodeRowView.CustomContextLoad customLoad(NodeType nt, NodeConfig nc, AgentStepConfig step,
                                                         Map<Long, CustomContextScope> customScopes) {
        if (nc == null) return null;
        int targeting = (int) customScopes.values().stream()
                .filter(scope -> NodeContextViewService.targets(nt, scope)).count();
        return new NodeRowView.CustomContextLoad(NodeContextViewService.hasSlot(nc.getContextName(), step), targeting);
    }

    private NodeRowView row(NodeType nt, NodeConfig nc, Set<String> activeNative,
                            Long versionId, Map<String, List<String>> descriptionCache,
                            NodeRowView.CustomContextLoad customLoad) {
        String flowNote = NodeOrder.FLOW_NOTE.get(nt);
        if (nc == null) {
            return new NodeRowView(nt, nt.isOptional(), false, nt.isToolCalling(),
                    flowNote, null, null, null, null, null, null);
        }
        String contextName = nc.getContextName();
        // 카탈로그는 contextName 당 1회만 조회한다 — node 마다 부르면 화면 한 장에 왕복이 node 수만큼이다.
        List<String> catalog = contextName == null || contextName.isBlank() ? List.of()
                : descriptionCache.computeIfAbsent(contextName,
                        name -> promptService.listDescriptions(name, versionId));
        List<String> tools = nativeToolDefaults.withRequired(nt, nc.getToolNameList(), activeNative);
        return new NodeRowView(nt, nt.isOptional(), true, nt.isToolCalling(),
                flowNote,
                contextName,
                promptSummary(contextName, nc.getUserPromptDescription(), catalog),
                promptSummary(contextName, nc.getSystemPromptDescription(), catalog),
                toolRefs(nt, tools, activeNative),
                describeOverride(NodeOverrideJson.parse(nc)),
                customLoad);
    }

    private List<ToolRefView> toolRefs(NodeType nt, List<String> names, Set<String> activeNative) {
        List<ToolRefView> out = new ArrayList<>(names.size());
        for (String name : names) {
            out.add(new ToolRefView(name, nativeToolDefaults.categoryOf(name),
                    toolRefLegibility.tagOf(nt, name, activeNative)));
        }
        return out;
    }

    /**
     * 걸린 프롬프트 = description. 정상일 땐 그것만 보이면 되고, <b>붙어는 있는데 실물이 없는
     * 상태</b>만 표시한다 — 배포에서 흔한 stale 매핑 신호다. 본문의 유무가 아니라 카탈로그 등재
     * 여부로 판정하는 것은 줄마다 본문을 읽으면 화면 한 장이 text_store 조회 수십 번이 되기
     * 때문이다(본문 부재는 미리보기가 말한다).
     */
    static String promptSummary(String contextName, String description, List<String> catalog) {
        if (description == null || description.isBlank()) return null;
        String tag = promptTag(contextName, description, catalog);
        return tag.isEmpty() ? description : description + "  " + tag;
    }

    /** 목록 한 줄과 편집기 선택지가 같은 상태를 같은 말로 부르도록 한 곳에서 짓는다. 살아 있으면 빈 문자열. */
    private static String promptTag(String contextName, String description, List<String> catalog) {
        if (contextName == null || contextName.isBlank()) return "(!) no contextName";
        if (!catalog.contains(description)) return "(!) not in this scope";
        return "";
    }

    /**
     * 살아 있는 description + <b>그 밖의 저장된 description</b> — {@link #toolChoices} 의 마지막 갈래와 같은 까닭이다.
     * 빠지면 stale 매핑이 걸린 칸의 select 가 "(none)" 을 보여, "안 보인다" 와 "안 걸었다" 가 구별되지 않는다.
     */
    private List<PromptChoiceView> promptChoices(NodeConfig nc, Long versionId) {
        String contextName = nc.getContextName();
        List<String> catalog = contextName == null || contextName.isBlank() ? List.of()
                : promptService.listDescriptions(contextName, versionId);
        Set<String> listed = new LinkedHashSet<>(catalog);
        List<PromptChoiceView> out = new ArrayList<>();
        for (String description : listed) {
            out.add(new PromptChoiceView(description, ""));
        }
        for (String stored : new String[]{nc.getSystemPromptDescription(), nc.getUserPromptDescription()}) {
            if (stored == null || stored.isBlank() || !listed.add(stored)) continue;
            out.add(new PromptChoiceView(stored, promptTag(contextName, stored, catalog)));
        }
        return out;
    }

    /**
     * node 하나의 편집 선택지. 행이 없으면 기본값으로 그린다 — 저장하지는 않는다.
     */
    public NodeEditorView editor(Long universeId, Long requestedVersionId, NodeType nodeType) {
        Long versionId = pinnedVersion(universeId, requestedVersionId);
        boolean enabled = nodeConfigEditService.configOf(universeId, versionId, nodeType).isPresent();
        // 편집기를 여는 것은 읽기다 — ensure 를 부르면 꺼진 optional node 가 열어본 것만으로 켜진다.
        NodeConfig nc = nodeConfigEditService.draftOf(universeId, versionId, nodeType);
        String contextName = nc.getContextName();
        PromptType promptType = PromptType.fromPromptName(contextName);
        return new NodeEditorView(
                nodeType,
                contextName,
                nodeType.isOptional(),
                enabled,
                nodeType.isToolCalling(),
                promptType != null && !promptType.getFormatFields().isEmpty(),
                nc.getUserPromptDescription(),
                nc.getSystemPromptDescription(),
                promptChoices(nc, versionId),
                nodeType.isToolCalling() ? toolChoices(nc, nodeType, versionId) : List.of(),
                NodeOverrideJson.parse(nc),
                nodeType.getDefaultMaxIterations(),
                NodeOverrideChoices.switchDefaults(nodeType),
                NodeOverrideChoices.numberDefaults(nodeType),
                NodeOverrideChoices.EFFORT,
                nodeType.isToolCalling() ? List.copyOf(ToolDeferral.defaultResident(nodeType)) : List.of(),
                nodeType.isToolCalling() ? List.of(ToolName.SKILL.wire(), ToolName.ASK_USER_QUESTION.wire()) : List.of(),
                // Orchestrator 는 QUVI 의 MCP 서버를 client 로 부른다 — 그 서버가 꺼진 배포에서는 Orchestrator 도 서지 않는다.
                nodeType == NodeType.ORCHESTRATOR && mcpServerEnabled
                        ? builtinMcps(universeId, versionId) : List.of());
    }

    // 데이터 표면의 tools/list 가 고르는 그대로 — 질의 agent 의 도구는 SQL_AGENT 에 link 된 것, 알림 도구는 받는 곳이 있을 때.
    private List<BuiltinMcpView> builtinMcps(Long universeId, Long versionId) {
        AgentStepConfig sqlAgent = nodeConfigResolver.resolveOne(
                nodeConfigEditService.draftOf(universeId, versionId, NodeType.SQL_AGENT), versionId);
        List<String> sqlAgentTools = AgentStepConfig.linkedToolDefinitions(List.of(sqlAgent),
                NodeType.SQL_AGENT).stream().map(ToolDefinition::getName).toList();
        return BuiltinMcpView.of(toolPolicyService.read(), sqlAgentTools,
                !notificationGate.recipients(universeId).isEmpty());
    }

    /**
     * 그 node 에 핸들러가 있는 active 네이티브 도구 + MCP live 목록 + <b>그 밖의 저장된 이름</b>.
     *
     * <p>핸들러로 거르는 것은 옛 pipeline_type 태그와 다르다 — 태그는 운영자가 고치는 값이라 거르면 고칠 자리가
     * 또 필요했지만, 핸들러 범위는 코드가 정한 사실이라 고칠 자리가 없다. 거르지 않으면 골라도 부를 때마다
     * 실패하는 도구가 선택지에 선다.
     *
     * <p>마지막 갈래가 이 목록의 요점이다 — 이 줄이 없던 시절 목록은 "카탈로그 ∩ 설정" 이라
     * 죽은 이름이 안 보였고, MCP Server가 죽어 카탈로그가 비면 설정이 지워진 것처럼 보였다.
     * "안 보인다" 와 "없다" 가 구별되지 않았다.
     */
    private List<ToolChoiceView> toolChoices(NodeConfig nc, NodeType nodeType, Long versionId) {
        List<Tool> active = toolService.findActiveByScope(versionId);
        // 필수 도구는 실행이 배선 밖에서도 싣는다 — 화면도 켜진 것으로 그려야 저장한 배선과 받는 것이 같아 보인다.
        List<String> received = nativeToolDefaults.withRequired(nodeType, nc.getToolNameList(),
                active.stream().map(Tool::getToolName).toList());
        Set<String> on = new HashSet<>(received);
        List<ToolChoiceView> out = new ArrayList<>();
        Set<String> listed = new LinkedHashSet<>();
        Set<String> unhandled = new HashSet<>();
        // agent 에는 링크하지 않아도 짝과 함께 서는 도구가 있다 — 그것은 이미 받고 있으니 "받지 못했다" 고 하지 않는다.
        Set<String> standing = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        if (nodeType == NodeType.QUVI_BOT) {
            standing.addAll(StandingTools.standingWith(received, name -> true));
        }
        for (Tool t : active) {
            if (!NodeToolHandlers.handles(nodeType, t.getToolName())) {
                unhandled.add(t.getToolName());
                continue;
            }
            if (!listed.add(t.getToolName())) continue;
            boolean wired = on.contains(t.getToolName());
            // 기본 배선은 node 를 처음 만들 때만 걸린다 — 뒤에 나온 기본 도구는 기존 node 에 저절로 붙지 않아, 표시가 없으면
            // 운영자는 그 도구가 이 배포에 없다는 것을 모른다.
            boolean unreceived = !wired && !standing.contains(t.getToolName())
                    && nativeToolDefaults.isDefaultIn(t.getToolName(), nodeType);
            out.add(new ToolChoiceView(t.getToolName(), t.getDescription(),
                    nativeToolDefaults.categoryOf(t.getToolName()), wired,
                    unreceived ? toolRefLegibility.unreceivedDefaultTag() : "",
                    unreceived ? toolRefLegibility.unreceivedDefaultHint(nodeType) : "", unreceived,
                    nativeToolDefaults.isRequiredIn(t.getToolName(), nodeType)));
        }
        for (McpToolEntry e : mcpToolService.listAvailable()) {
            String name = e.definition().getName();
            if (!listed.add(name)) continue;
            out.add(new ToolChoiceView(name, orEmpty(e.definition().getDescription()),
                    NativeToolDefaults.MCP_CATEGORY, on.contains(name), "", "", false, false));
        }
        for (String name : nc.getToolNameList()) {
            if (!listed.add(name)) continue;
            boolean noHandler = unhandled.contains(name);
            out.add(new ToolChoiceView(name, "", nativeToolDefaults.categoryOf(name), true,
                    noHandler ? toolRefLegibility.unhandledTag() : toolRefLegibility.missingTag(name),
                    noHandler ? toolRefLegibility.unhandledHint() : toolRefLegibility.missingHint(name), false, false));
        }
        return out;
    }

    // ── 쓰기 ──

    /**
     * 편집기가 돌려보낸 것을 검증해 저장한다.
     *
     * <p>계약: 카탈로그에 없는 프롬프트 description 과, 카탈로그에도 없고 지금 저장돼 있지도 않은
     * 도구 이름은 {@link IllegalArgumentException} 이다. 통과시키면 실행 시 로그 한 줄만 남기고
     * 조용히 탈락하는데, 그것은 창구가 자유 입력이던 시절의 상태다.
     *
     * <p>저장된 orphan 이름은 통과한다 — 편집기가 ON 으로 그려 놓은 것을 저장에서 버리면 "켜진 걸
     * 보여주고 저장은 버리는" 창구가 된다.
     *
     * <p>한 트랜잭션이다 — {@code ensure} 가 없던 node 의 행을 만든 뒤 설명·도구 이름 검증이 던지면 그 행도 함께 되돌아가, 거절된
     * Apply 가 꺼져 있던 node 를 켜 두지 않는다.
     */
    @Transactional
    public NodeConfig apply(Long universeId, Long requestedVersionId,
                            NodeType nodeType, NodeConfigPatch patch) {
        // Trigger 의 node 칸과 같은 기준으로 거절한다 — 행을 만들기(ensure) 전이라 거절된 Apply 가 node 를 켜지 않는다.
        String refusal = null;
        if (patch.override() != null) {
            refusal = NodeOverrideChoices.stallCountRefusal(patch.override());
            if (refusal == null) refusal = NodeOverrideChoices.loopTimeRefusal(patch.override());
            if (refusal == null) refusal = NodeOverrideChoices.presetEffortsRefusal(patch.override());
            if (refusal == null) refusal = NodeOverrideChoices.decisionRefusal(nodeType, patch.override());
            if (refusal == null) NodeOverrideChoices.dropUnusedDecisionValues(patch.override());
            if (refusal == null) refusal = decisionHeadRefusal(universeId, nodeType, patch.override());
        }
        if (refusal != null) {
            throw new IllegalArgumentException(refusal);
        }
        Long versionId = pinnedVersion(universeId, requestedVersionId);
        NodeConfig nc = nodeConfigEditService.ensure(universeId, versionId, nodeType);
        String contextName = nc.getContextName();
        if (patch.override() != null) {
            String thresholdRefusal = NodeOverrideChoices.unmeasuredThresholdRefusal(patch.override(),
                    NodeOverrideJson.parse(nc), List.of());
            if (thresholdRefusal != null) {
                throw new IllegalArgumentException(thresholdRefusal);
            }
        }

        // 두 칸이 한 선택지 목록을 함께 그리므로 행에 저장된 값은 어느 칸에 골라도 통과한다 — 앞 칸을 고치기 전에 읽어 둔다.
        Set<String> storedOnRow = new HashSet<>();
        storedOnRow.add(nc.getSystemPromptDescription());
        storedOnRow.add(nc.getUserPromptDescription());
        if (patch.userPromptDescription() != null) {
            nc.setUserPromptDescription(checkedDescription(contextName,
                    patch.userPromptDescription(), storedOnRow, versionId));
        }
        if (patch.systemPromptDescription() != null) {
            nc.setSystemPromptDescription(checkedDescription(contextName,
                    patch.systemPromptDescription(), storedOnRow, versionId));
        }
        if (patch.toolNames() != null) {
            nc.setToolNameList(checkedToolNames(nc, nodeType, patch.toolNames(), versionId));
        }
        if (patch.override() != null) {
            patch.override().setResidentTools(normalizedNames(patch.override().getResidentTools()));
            patch.override().setPresetEfforts(withoutBlanks(patch.override().getPresetEfforts()));
            nc.setNodeOverride(NodeOverrideJson.serialize(patch.override()));
        }
        return nodeConfigEditService.save(universeId, nc);
    }

    // 가리키는 head 는 이 Universe 의 이 node 의 것이어야 한다 — 다른 Universe 의 head 를 id 로 가리키면 그 가중치가 이 Universe 의 질문에 쓰인다
    private String decisionHeadRefusal(Long universeId, NodeType nodeType, NodeOverride override) {
        Long headId = override.getDecisionHeadId();
        if (headId == null) return null;
        boolean ours = decisionHeadRepository.findByIdAndUniverseId(headId, universeId)
                .filter(h -> h.getNodeType() == nodeType).isPresent();
        return ours ? null : "decisionHeadId is not a Decision Head of this Universe's " + nodeType + ": " + headId;
    }

    /**
     * 함정: 지금 행에 저장돼 있는 값은 어느 칸의 것이든 카탈로그에 없어도 통과한다. 안 그러면 stale 매핑이 걸린 node 는
     * <b>도구만 고치려 해도</b> 프롬프트까지 함께 고쳐야 저장이 된다 — 창구가 무관한 수정을 인질로
     * 잡는다. 막으려는 것은 새로 들어오는 오타이지 이미 들어와 있는 값이 아니다.
     */
    private String checkedDescription(String contextName, String description,
                                      Set<String> storedOnRow, Long versionId) {
        if (description.isBlank()) return null;
        if (storedOnRow.contains(description)) return description;
        List<String> catalog = contextName == null || contextName.isBlank() ? List.of()
                : promptService.listDescriptions(contextName, versionId);
        if (!catalog.contains(description)) {
            throw new IllegalArgumentException(
                    "no such prompt in this scope: " + contextName + " / " + description);
        }
        return description;
    }

    private List<String> checkedToolNames(NodeConfig nc, NodeType nodeType,
                                          List<String> names, Long versionId) {
        Set<String> allowed = new HashSet<>(nc.getToolNameList());
        List<ToolChoiceView> choices = toolChoices(nc, nodeType, versionId);
        for (ToolChoiceView choice : choices) {
            allowed.add(choice.name());
        }
        List<String> out = new ArrayList<>(names.size());
        for (String name : names) {
            if (name == null || name.isBlank()) continue;
            if (!allowed.contains(name)) {
                throw new IllegalArgumentException("no such tool for " + nodeType + ": " + name);
            }
            if (!out.contains(name)) out.add(name);
        }
        Set<String> kept = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        kept.addAll(out);
        List<String> dropped = choices.stream().filter(ToolChoiceView::required).map(ToolChoiceView::name)
                .filter(name -> !kept.contains(name)).toList();
        if (!dropped.isEmpty()) {
            throw new IllegalArgumentException(requiredRefusal(nodeType, dropped));
        }
        return out;
    }

    /** 필수 도구를 빼려는 저장을 거절하는 문장 — 화면과 설정 카드가 같은 말을 한다. */
    public static String requiredRefusal(NodeType nodeType, List<String> dropped) {
        return nodeType + " cannot do without " + String.join(", ", dropped)
                + " — a required tool on this node stays on.";
    }

    // ── override ──

    /** null 은 "기본값을 따름" 이라 그대로 두고, 빈 목록은 "전부 Deferred" 라는 값이라 남긴다. 이름은 다듬고 겹침을 걷는다. */
    private static List<String> normalizedNames(List<String> names) {
        if (names == null) return null;
        return names.stream().filter(n -> n != null && !n.isBlank()).map(String::trim).distinct().toList();
    }

    /** 값을 비운 Effort Preset 은 그 node 의 effort 를 따른다는 뜻이라 키째 걷는다. 다 비면 null. */
    private static Map<String, String> withoutBlanks(Map<String, String> presetEfforts) {
        if (presetEfforts == null) return null;
        Map<String, String> kept = new TreeMap<>();
        presetEfforts.forEach((preset, effort) -> {
            if (effort != null && !effort.isBlank()) kept.put(preset, effort);
        });
        return kept.isEmpty() ? null : kept;
    }

    /** 목록 한 줄에 실리는 override 요약. 항목이 없으면 {@code null}. */
    static String describeOverride(NodeOverride ov) {
        if (ov == null || !ov.hasAnyNodeOverride()) return null;
        List<String> parts = new ArrayList<>();
        if (ov.getModelType() != null) parts.add("type=" + ov.getModelType());
        if (ov.getModelName() != null) parts.add("model=" + ov.getModelName());
        if (ov.getUrl() != null) parts.add("url=" + ov.getUrl());
        if (ov.getTemperature() != null) parts.add("temp=" + ov.getTemperature());
        if (ov.getMaxTokens() != null) parts.add("maxTokens=" + ov.getMaxTokens());
        if (ov.getTopP() != null) parts.add("topP=" + ov.getTopP());
        if (ov.getTopK() != null) parts.add("topK=" + ov.getTopK());
        if (ov.getThinkingBudget() != null) parts.add("thinking=" + ov.getThinkingBudget());
        if (ov.getVerbosity() != null) parts.add("verbosity=" + ov.getVerbosity());
        if (ov.getEffort() != null) parts.add("effort=" + ov.getEffort());
        if (ov.getPresetEfforts() != null) parts.add("presetEfforts=" + ov.getPresetEfforts());
        if (ov.getParallelToolCalls() != null) parts.add("parallelToolCalls=" + ov.getParallelToolCalls());
        if (ov.getMaxIterations() != null) parts.add("maxIter=" + ov.getMaxIterations());
        if (ov.getMaxRepeatedFailures() != null) parts.add("callRepeat=" + ov.getMaxRepeatedFailures());
        if (ov.getNoProgressWarnAfter() != null) parts.add("noProgressWarn=" + ov.getNoProgressWarnAfter());
        if (ov.getSameToolWarnAfter() != null) parts.add("sameToolWarn=" + ov.getSameToolWarnAfter());
        if (ov.getFinalOnLimit() != null) parts.add("finalOnLimit=" + ov.getFinalOnLimit());
        if (ov.getFinalAfterDataResponse() != null) parts.add("finalAfterDataResponse=" + ov.getFinalAfterDataResponse());
        if (ov.getTextToolCallGuard() != null) parts.add("textToolCallGuard=" + ov.getTextToolCallGuard());
        if (ov.getLengthRetryNudge() != null) parts.add("lengthRetryNudge=" + ov.getLengthRetryNudge());
        if (ov.getToolCallRequired() != null) parts.add("toolCallRequired=" + ov.getToolCallRequired());
        if (ov.getExecuteSqlFromText() != null) parts.add("executeSqlFromText=" + ov.getExecuteSqlFromText());
        if (ov.getRetryCount() != null) parts.add("retry=" + ov.getRetryCount());
        if (ov.getResultViewMaxChars() != null) parts.add("resultViewChars=" + ov.getResultViewMaxChars());
        if (ov.getMaxLoopSeconds() != null) parts.add("maxLoopSec=" + ov.getMaxLoopSeconds());
        if (ov.getConcurrentToolExecution() != null) parts.add("concurrentTools=" + ov.getConcurrentToolExecution());
        if (ov.getDataResponseFallback() != null) parts.add("dataResponseFallback=" + ov.getDataResponseFallback());
        if (ov.getResidentTools() != null) parts.add("resident=" + ov.getResidentTools().size());
        return String.join(" ", parts);
    }

    private static String orEmpty(String s) {
        return s == null ? "" : s;
    }
}
