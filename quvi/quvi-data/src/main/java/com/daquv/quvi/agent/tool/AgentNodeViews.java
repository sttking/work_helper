package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.agent.tool.CodeMappingReadHandler.dataOf;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.agent.tool.dto.AgentNodeViewArgs;
import com.daquv.quvi.agent.tool.settings.AgentNodesSettingArea;
import com.daquv.quvi.agent.tool.settings.SettingAction;
import com.daquv.quvi.agent.tool.settings.SettingField;
import com.daquv.quvi.controller.AgentNodeConfigController;
import com.daquv.quvi.controller.ContextEditController;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.service.tool.ToolResponse;

/**
 * ListContexts area agentNodes 의 view — Agent 화면이 읽는 것(node 목록·편집기·node 가 받는 것, prompt·tool·response format 의 본문,
 * node 편집기가 따르는 Universe 설정 하나)을 화면과 같은 컨트롤러로 대화의 Version 에서 읽는다. 역할은 영역의 읽는 사람이 이미 쟀고
 * 컨트롤러가 다시 잰다. Universe 는 컨트롤러가 부른 사람의 것으로 푼다 — 화면의 요청처럼 인자로 받지 않는다.
 */
public class AgentNodeViews implements SettingAreaPart {

    static final String NODES = "nodes";
    static final String NODE = "node";
    static final String NODE_CONTEXT = "nodeContext";
    static final String PROMPTS = "prompts";
    static final String TOOLS = "tools";
    static final String RESPONSE_FORMATS = "responseFormats";

    private final AgentNodeConfigController nodes;
    private final ContextEditController context;

    public AgentNodeViews(AgentNodeConfigController nodes, ContextEditController context) {
        this.nodes = nodes;
        this.context = context;
    }

    @Override
    public String area() {
        return AgentNodesSettingArea.NAME;
    }

    @Override
    public List<SettingAction> views() {
        SettingField nodeType = SettingField.of("nodeType", "string").requiredOnAdd()
                .oneOf(Arrays.stream(NodeType.values()).map(Enum::name).toList());
        return List.of(
                new SettingAction(NODES, "Every node grouped by agent in run order, off optional nodes included: "
                        + "prompts and tools wired to each, its override in short, how many custom contexts target it.",
                        List.of()),
                new SettingAction(NODE, "One node's editor: its wiring, saved override and every value it may take "
                        + "(prompt variants, tools, switch and number defaults, effort choices, "
                        + "Resident tools). Reading does not turn an optional node on.", List.of(nodeType)),
                new SettingAction(NODE_CONTEXT, "What one node receives when it runs: prompt bodies, response format, "
                        + "tools (Resident or Deferred) and custom contexts — on the saved wiring, or on the unsaved "
                        + "choices given (nothing is saved).", List.of(nodeType,
                        SettingField.of("systemPromptDescription", "string").note("a variant from view node"),
                        SettingField.of("userPromptDescription", "string").note("a variant from view node"),
                        SettingField.of("toolNames", "string").note("comma-separated; \"\" is none"),
                        SettingField.of("residentTools", "string").note("comma-separated; \"\" makes every tool "
                                + "Deferred"),
                        SettingField.of("residentToolsDefault", "boolean").note("true: the product's Resident tools, "
                                + "ahead of residentTools"))),
                new SettingAction(PROMPTS, "Every prompt with its body and id; productOwned ones are read-only.",
                        List.of(SettingField.of("name", "string").note("only this prompt name's variants — a node's "
                                + "contextName"))),
                new SettingAction(TOOLS, "Every active tool with its description, parameters and id.", List.of()),
                new SettingAction(RESPONSE_FORMATS, "Every active response format with its schema and id.", List.of()));
    }

    @Override
    public String view(ToolState state, Long universeId, String view, Map<String, Object> filters,
                       Integer offset) {
        AgentNodeViewArgs a = ReadToolResponse.bind(filters, AgentNodeViewArgs.class);
        Long versionId = state.getVersionId();
        return switch (view) {
            case NODES -> ReadToolResponse.read(view, offset, () -> dataOf(nodes.groups(null, versionId)));
            case NODE -> {
                NodeType type = nodeType(view, a.nodeType());
                yield ReadToolResponse.read(view, offset, () -> dataOf(nodes.editor(type, null, versionId)));
            }
            case NODE_CONTEXT -> {
                NodeType type = nodeType(view, a.nodeType());
                yield ReadToolResponse.read(view, offset, () -> dataOf(nodes.context(type, null, versionId,
                        a.systemPromptDescription(), a.userPromptDescription(), a.toolNames(), a.residentTools(),
                        a.residentToolsDefault())));
            }
            case PROMPTS -> ReadToolResponse.read(view, offset, () -> dataOf(context.prompts(versionId, a.name())));
            case TOOLS -> ReadToolResponse.read(view, offset, () -> dataOf(context.tools(versionId)));
            case RESPONSE_FORMATS -> ReadToolResponse.read(view, offset,
                    () -> dataOf(context.responseFormats(versionId)));
            default -> throw new IllegalStateException(view);
        };
    }

    // 화면의 요청은 모르는 node 를 주소에서 거절한다 — 컨트롤러에 닿기 전에 고칠 값과 함께 거절한다.
    private static NodeType nodeType(String view, String value) {
        String given = ReadToolResponse.require(view, "nodeType", value == null || value.isBlank() ? null : value);
        NodeType type = NodeType.byStoredName(given.strip());
        if (type == null) {
            throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT, "nodeType `" + given + "` is not one of "
                    + Arrays.toString(NodeType.values()));
        }
        return type;
    }
}
