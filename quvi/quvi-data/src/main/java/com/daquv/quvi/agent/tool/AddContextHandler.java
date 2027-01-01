package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.AddContextArgs;
import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.dto.context.PromptCreateRequestDto;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.suggestion.NewItemIdentity;
import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.prompt.PromptManagementService;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 운영자 prompt(새 description)와 universe 소유 custom memory·skill 을 branch 에 만든다. tool·responseFormat 은
 * 제품 소유라 만들 자리가 없다.
 */
public class AddContextHandler extends AbstractToolHandler<ToolState, AddContextArgs> {

    private final PromptManagementService promptManagementService;
    private final AgentCustomContextService agentCustomContextService;
    private final ContextScopeService contextScopeService;
    private final SeedOwnership seedOwnership;
    private final NewItemIdentity newItemIdentity;

    public AddContextHandler(PromptManagementService promptManagementService,
                             AgentCustomContextService agentCustomContextService,
                             ContextScopeService contextScopeService,
                             SeedOwnership seedOwnership,
                             NewItemIdentity newItemIdentity) {
        super(AddContextArgs.class);
        this.promptManagementService = promptManagementService;
        this.agentCustomContextService = agentCustomContextService;
        this.contextScopeService = contextScopeService;
        this.seedOwnership = seedOwnership;
        this.newItemIdentity = newItemIdentity;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.ADD_CONTEXT.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, AddContextArgs args) {
        // 진입 boundary 가 정했거나 agent 가 연 branch 를 state 로 받는다 — EditContextHandler 와 같다.
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "No active semantic layer version. Select a DB and create a version first.");
        }
        String type = ListContextHandler.validateWritableType(args.type());
        if (type == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    ListContextHandler.WRITABLE_TYPES_MESSAGE + " and cannot be created here.");
        }
        if (args.name() == null || args.name().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'name' is required");
        }
        if (args.content() == null || args.content().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'content' is required");
        }
        return ListContextHandler.TYPE_PROMPT.equals(type)
                ? addPrompt(args.name().trim(), args.description(), args.content(),
                        args.agentTypes(), args.nodes(), versionId)
                : addCustom(state, type, args.name().trim(), args.description(), args.content(),
                        args.agentTypes(), args.nodes(), versionId);
    }

    private String addPrompt(String name, String description, String content,
                             List<String> agentTypes, List<String> nodes, Long versionId) {
        if (description == null || description.isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "'description' is required for type=prompt — it is what tells the new prompt apart from"
                            + " the others under the same name.");
        }
        String desc = description.trim();
        if (seedOwnership.ownsPrompt(desc)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "description '" + desc + "' starts with the"
                    + " reserved word '" + SeedOwnership.RESERVED_PREFIX + "' — those prompts are product-owned."
                    + " Pick a description that does not start with it.");
        }
        // agentTypes 는 prompt 이름 단위로 Universe 에 하나라, 새 행 하나를 만들면서 바꾸면 같은 이름의
        // 기존 prompt 전부가 즉시(branch 밖에서) 바뀐다.
        if (agentTypes != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "agentTypes is not set for type=prompt — it belongs to the prompt name and is shared"
                            + " by every prompt under it. Drop the argument.");
        }
        if (nodes != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "nodes is only for type=memory/skill — a prompt reaches a node through the node's wiring."
                            + " Drop the argument.");
        }
        String taken = taken(versionId, ListContextHandler.TYPE_PROMPT, name, desc);
        if (taken != null) {
            return taken;
        }
        Set<AgentType> current = contextScopeService.scopeOf(ContextScopeKind.PROMPT, versionId, name);

        PromptCreateRequestDto dto = new PromptCreateRequestDto();
        dto.setPromptName(name);
        dto.setDescription(desc);
        dto.setContent(content);
        // service 는 create 때 이름의 범위를 덮어쓴다 — 지금 값을 그대로 넘겨 바뀌지 않게 한다.
        dto.setAgentTypes(current.stream().map(Enum::name).toList());
        promptManagementService.createPrompt(dto, versionId);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", "Prompt created on branch " + versionId + ". It is not wired to any node yet —"
                + " wire it with ListContexts/EditContext area agentNodes (a card the person applies), or the operator picks"
                + " it in the admin Agent screen (Context menu, that node's prompt selector).");
        data.put("name", name);
        data.put("description", desc);
        return ToolResponse.success(data);
    }

    private String addCustom(ToolState state, String type, String name, String description,
                             String content, List<String> agentTypes, List<String> nodes, Long versionId) {
        boolean skill = ListContextHandler.TYPE_SKILL.equals(type);
        if (!skill && description != null && !description.isBlank()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "type=memory has no trigger condition — it is loaded on every question. Drop 'description',"
                            + " or use type=skill.");
        }
        if (nodes == null || nodes.isEmpty()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                    "'nodes' is required for type=memory/skill — pick at least one node of the chosen agentTypes"
                            + " that takes custom context (e.g. schemaLinking, sqlAgent, label). An empty list"
                            + " does not mean every node.");
        }
        Set<AgentType> types;
        Set<NodeType> nodeTypes;
        try {
            types = parseAgentTypes(agentTypes);
            nodeTypes = parseNodes(nodes);
        } catch (IllegalArgumentException e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getMessage());
        }
        String taken = taken(versionId, type, name, null);
        if (taken != null) {
            return taken;
        }
        AgentCustomContext saved = agentCustomContextService.createUniverseForConsoleTrusted(
                skill ? AgentCustomContextKind.SKILL : AgentCustomContextKind.MEMORY,
                name, skill ? description : null, content, versionId, types, nodeTypes,
                state.getActingUserId());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", "Custom " + type + " created and turned on, on branch " + versionId + ".");
        data.put("name", saved.getTitle());
        data.put("agentTypes", saved.getAgentTypes().stream().map(Enum::name).sorted().toList());
        data.put("nodes", ListContextHandler.nodesOf(saved));
        return ToolResponse.success(data);
    }

    private String taken(Long versionId, String type, String name, String description) {
        Map<String, Object> identity = new LinkedHashMap<>();
        identity.put("type", type);
        identity.put("name", name);
        identity.put("description", description);
        String taken = newItemIdentity.takenOn(versionId, ToolName.ADD_CONTEXT.wire(), identity);
        return taken == null ? null
                : ToolResponse.error(ToolResponse.INVALID_ARGUMENT, taken + " To change it, use editContext.");
    }

    /** node 는 이름(sqlAgent) 으로도 enum 이름(SQL_AGENT) 으로도 받는다 — 모델이 화면·로그에서 본 철자를 그대로 쓴다. */
    public static Set<NodeType> parseNodes(List<String> values) {
        Set<NodeType> out = EnumSet.noneOf(NodeType.class);
        for (String v : values) {
            String token = v == null ? "" : v.trim();
            NodeType found = null;
            for (NodeType node : NodeType.values()) {
                if (node.name().equalsIgnoreCase(token) || node.getNodeName().equalsIgnoreCase(token)) {
                    found = node;
                }
            }
            if (found == null) {
                throw new IllegalArgumentException("Unknown node '" + v + "'. Use a node name such as schemaLinking,"
                        + " sqlAgent, label — the nodes of the chosen agentTypes that take custom context.");
            }
            out.add(found);
        }
        return out;
    }

    /**
     * 저장된 AddContext·SuggestAddContext 인자를 지금 이름으로 읽는다 — 이름을 바꾸기 전에 쌓인 Suggestion 은
     * {@code pipelineTypes} 로 들고 있다.
     */
    public static Map<String, Object> currentArgNames(Map<String, ?> args) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (args != null) {
            args.forEach((k, v) -> out.putIfAbsent("pipelineTypes".equals(k) ? "agentTypes" : k, v));
        }
        return out;
    }

    /** @return {@code null} 이면 기본값 — 빈 배열도 기본값으로 접지 않고 service 가 거부하게 둔다 */
    public static Set<AgentType> parseAgentTypes(List<String> values) {
        if (values == null) {
            return null;
        }
        Set<AgentType> types = EnumSet.noneOf(AgentType.class);
        for (String v : values) {
            try {
                types.add(AgentType.valueOf(v.trim()));
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("Unknown agentType '" + v + "'. One of: NL2SQL, BOT,"
                        + " ORCHESTRATOR");
            }
        }
        return types;
    }
}
