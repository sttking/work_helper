package com.daquv.quvi.service.agent;

import com.daquv.quvi.agent.common.prompt.AbstractPromptBuilder;
import com.daquv.quvi.agent.common.prompt.PromptType;
import com.daquv.quvi.agent.common.tool.ToolDeferral;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.common.tool.StandingTools;
import com.daquv.quvi.config.bootstrap.SeedPromptLanguage;
import com.daquv.quvi.dto.tool.ToolDefinition;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.NodeConfig;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.AgentCustomContextRepository;
import com.daquv.quvi.service.agentcustomcontext.CustomContextNodes;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScope;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScopes;
import com.daquv.quvi.service.agentcustomcontext.CustomContextSelection;
import com.daquv.quvi.service.agentcustomcontext.ProductSkills;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.tool.NativeToolDefaults;
import com.daquv.quvi.service.tool.ToolService;
import com.daquv.quvi.util.Strings;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * "이 node 가 무엇을 받는가" 를 푸는 읽기 하나. 실행이 쓰는 {@link NodeConfigResolver} 와 같은 길로 풀어, 화면이
 * 보여 주는 본문·도구·response format 이 실행이 받는 것과 같다.
 */
@Service
@RequiredArgsConstructor
public class NodeContextViewService {

    private final NodeConfigEditService nodeConfigEditService;
    private final NodeConfigResolver nodeConfigResolver;
    private final ContextVersionResolver contextVersionResolver;
    private final SlVersionService slVersionService;
    private final NativeToolDefaults nativeToolDefaults;
    private final ToolService toolService;
    private final AgentCustomContextRepository agentCustomContextRepository;
    private final CustomContextScopes scopes;
    private final SeedPromptLanguage promptLanguage;

    /**
     * @param draft        nullable. 편집 창이 아직 저장하지 않은 배선 — 각 항목의 {@code null} 은 저장된 값이고, 빈 문자열은 비움.
     *                     저장하지 않는다. 고르는 중에 결과를 보여 주기 위한 것이다. {@code override} 는 {@code residentTools}
     *                     만 읽는다(그 안의 {@code null} 은 seed 기본값) — 이 읽기가 보이는 것 중 override 가 정하는 것은 그것뿐이다
     * @param selection    nullable. session 이 version 의 켜짐 위에 얹은 선택
     */
    @Transactional(readOnly = true)
    public NodeContextView view(Long universeId, Long requestedVersionId, NodeType nodeType,
                                NodeConfigPatch draft, CustomContextSelection selection) {
        Long versionId = requestedVersionId != null ? requestedVersionId : contextVersionResolver.mainOf(universeId);
        String branchName = slVersionService.findVersionById(versionId)
                .map(v -> v.getBranchName()).orElse(null);

        // 실행 resolve 가 거는 복구를 같이 건다 — 저장하지 못하는 version(PR·병합본)에서는 복구가 메모리에만 서서, 저장된 행을 그대로
        // 보이면 "프롬프트 없음"·짧은 도구 목록을 보이는 동안 실행은 고친 배선을 받는다.
        NodeConfig stored = nodeConfigResolver.repairedForRead(universeId, versionId,
                nodeConfigEditService.draftOf(universeId, versionId, nodeType));
        NodeConfig nc = withDraft(stored, draft);
        AgentStepConfig step = nodeConfigResolver.resolveOne(nc, versionId);

        String contextName = nc.getContextName();
        PromptType promptType = PromptType.fromPromptName(contextName);
        boolean userSlot = promptType != null && !promptType.getFormatFields().isEmpty();

        List<String> residentTools = draft != null && draft.override() != null ? draft.override().getResidentTools()
                : step.getNodeOverride() == null ? null : step.getNodeOverride().getResidentTools();
        NodeContextView.ToolLoad tools = nodeType.isToolCalling()
                ? toolLoad(nodeType, versionId, nc.getToolNameList(), step.getToolDefinitions(), residentTools)
                : new NodeContextView.ToolLoad(false, List.of());
        NodeContextView.ResponseFormatBody format = step.getResponseFormat() == null ? null
                : new NodeContextView.ResponseFormatBody(step.getResponseFormat().getName(), step.getResponseFormat().getSchema());

        boolean slot = hasSlot(contextName, step);
        boolean skillPull = nodeType.isToolCalling() && ToolName.SKILL.linkedIn(new LinkedHashSet<>(nc.getToolNameList()));

        return new NodeContextView(
                nodeType, contextName, versionId, branchName, nodeType.isToolCalling(),
                new NodeContextView.PromptBody(nc.getSystemPromptDescription(), step.getSystemPromptContent()),
                userSlot ? new NodeContextView.PromptBody(nc.getUserPromptDescription(), step.getPromptContent()) : null,
                format, tools,
                customContext(nodeType, versionId, selection, slot, skillPull));
    }

    /** draft 는 저장된 행 위에 얹는다 — 편집 창이 보여 주지 않은 칸은 저장된 값 그대로다(patch 의 null 계약). */
    private static NodeConfig withDraft(NodeConfig stored, NodeConfigPatch draft) {
        NodeConfig nc = stored.unsavedCopy();
        if (draft == null) return nc;
        if (draft.systemPromptDescription() != null) nc.setSystemPromptDescription(Strings.blankToNull(draft.systemPromptDescription()));
        if (draft.userPromptDescription() != null) nc.setUserPromptDescription(Strings.blankToNull(draft.userPromptDescription()));
        if (draft.toolNames() != null) nc.setToolNameList(draft.toolNames());
        return nc;
    }

    private NodeContextView.ToolLoad toolLoad(NodeType nodeType, Long versionId, List<String> wired,
                                              List<ToolDefinition> resolved, List<String> residentTools) {
        List<ToolDefinition> defs = resolved == null ? List.of() : resolved;
        List<ToolDefinition> standing = standing(nodeType, versionId, defs);
        List<ToolDefinition> loaded = new ArrayList<>(defs);
        loaded.addAll(standing);
        // agent 는 함께 선 도구까지 한 목록으로 Resident·Deferred 를 가른다 — 함께 선 것을 빼고 재면 그 node 의 적재가 다르게 보인다.
        ToolDeferral deferral = ToolDeferral.of(nodeType, loaded, residentTools);
        Set<String> resolvedNames = defs.stream().map(ToolDefinition::getName).collect(Collectors.toSet());
        List<NodeContextView.ToolEntry> entries = new ArrayList<>();
        // 실행이 배선 밖에서 싣는 필수 도구도 이 node 가 받는 것이다.
        for (String name : nativeToolDefaults.withRequired(nodeType, wired,
                defs.stream().map(ToolDefinition::getName).toList())) {
            boolean missing = !resolvedNames.contains(name);
            entries.add(new NodeContextView.ToolEntry(name, nativeToolDefaults.categoryOf(name),
                    !missing && !deferral.isDeferred(name), missing, false));
        }
        for (ToolDefinition d : standing) {
            entries.add(new NodeContextView.ToolEntry(d.getName(), nativeToolDefaults.categoryOf(d.getName()),
                    !deferral.isDeferred(d.getName()), false, true));
        }
        return new NodeContextView.ToolLoad(deferral.active(), entries);
    }

    /**
     * agent 가 링크 없이 함께 받는 도구 중 이 version 에 있는 것. 실행처럼 해석된 도구만 짝을 세운다. 역할은 재지 않는다 —
     * 링크된 도구도 이 읽기는 역할로 거르지 않는다.
     */
    private List<ToolDefinition> standing(NodeType nodeType, Long versionId, List<ToolDefinition> resolved) {
        if (nodeType != NodeType.QUVI_BOT) return List.of();
        List<ToolDefinition> out = new ArrayList<>();
        for (String name : StandingTools.standingWith(
                resolved.stream().map(ToolDefinition::getName).toList(), name -> true)) {
            // 실행도 version 에 없는 짝은 조용히 세우지 않는다 — 여기서 "없음" 으로 띄우면 고칠 것 없는 경고가 된다.
            toolService.getByName(name, versionId).ifPresent(t -> out.add(ToolDefinition.builder()
                    .name(t.getToolName()).description(t.getDescription()).build()));
        }
        return out;
    }

    private NodeContextView.CustomContext customContext(NodeType nodeType, Long versionId,
                                                        CustomContextSelection selection, boolean slot, boolean skillPull) {
        List<AgentCustomContext> items = agentCustomContextRepository
                .findByVersionIdAndOwnerTypeOrderByPriorityAscIdAsc(versionId, AgentCustomContextOwnerType.UNIVERSE);
        Map<Long, CustomContextScope> declared = scopes.byId(items);

        List<NodeContextView.CustomContextEntry> entries = new ArrayList<>();
        for (AgentCustomContext c : items) {
            CustomContextScope scope = declared.get(c.getId());
            boolean active = c.isActive();
            boolean selected = selection != null ? selection.includes(c) : active;
            boolean targetsNode = targets(nodeType, scope);
            // skill 은 Skill 이 link 된 node 에만 목록이 선다 — 실행이 SkillSurface 로 거는 판정과 같다.
            boolean pullable = c.getKind() != AgentCustomContextKind.SKILL || skillPull;
            // 실행은 이 node 의 agent 의 제품 skill 과 이름이 겹친 custom skill 을 목록에서 뺀다.
            boolean productSkillName = c.getKind() == AgentCustomContextKind.SKILL
                    && ProductSkills.shadows(c.getTitle(), nodeType, promptLanguage.code());
            boolean loads = selected && slot && targetsNode && pullable && !productSkillName;
            entries.add(new NodeContextView.CustomContextEntry(
                    c.getTitle(), c.getKind().name(), c.getDescription(),
                    scope.agentTypes().stream().map(Enum::name).sorted().toList(),
                    scope.nodes().stream().map(Enum::name).toList(), targetsNode,
                    active, selected, productSkillName, loads));
        }
        return new NodeContextView.CustomContext(slot, skillPull, selection != null, entries);
    }

    /**
     * 이 node 에 주입 자리가 섰는가. node 목록과 이 읽기가 같은 판정을 쓴다.
     *
     * @param step nullable — 풀리지 않은 node 는 자리가 없다
     */
    static boolean hasSlot(String contextName, AgentStepConfig step) {
        // 선언에 더해 지금 배선된 본문에 토큰이 있어야 자리다 — 운영자가 본문에서 자리를 지운 node 에 "실림" 을 띄우면 안 된다.
        return declaresSlot(contextName) && step != null
                && AbstractPromptBuilder.carriesCustomContextSlot(step.getPromptContent(), step.getSystemPromptContent());
    }

    /** 이 contextName 의 prompt 가 {@code {custom_context}} 자리를 선언하는가 — 없으면 무엇을 켜도 그 node 에는 안 실린다. */
    static boolean declaresSlot(String contextName) {
        PromptType promptType = PromptType.fromPromptName(contextName);
        return promptType != null && AbstractPromptBuilder.declaresCustomContext(promptType);
    }

    /** 항목이 이 node 의 prompt 에 실리는가 — 고른 자리이거나 이 node 가 대신하는 자리. node 목록과 이 읽기가 같은 판정을 쓴다. */
    static boolean targets(NodeType nodeType, CustomContextScope scope) {
        // scope.nodes().contains(node) 가 아니다 — 그건 주입 자리를 안 봐서, 자리 없는 node 를 고른 항목이 그 node 를 겨눈 것으로
        // 세지고 node 목록이 고칠 것 없는 node 에 "자리 없음" 경고를 띄운다.
        return CustomContextNodes.consumes(nodeType)
                && CustomContextNodes.agentsReadBy(nodeType).stream().anyMatch(scope.agentTypes()::contains)
                && CustomContextNodes.loadsAt(scope.effectiveNodes(), nodeType);
    }
}
