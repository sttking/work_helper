package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.GetContextArgs;
import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ResponseFormatMain;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.repository.ResponseFormatMainRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.prompt.PromptContentHelper;
import lombok.extern.slf4j.Slf4j;

import java.util.LinkedHashMap;
import java.util.Map;

@Slf4j
public class GetContextHandler extends AbstractToolHandler<ToolState, GetContextArgs> {

    // 고치려다 거절당하는 왕복을 읽는 자리에서 끊는다.
    private static final String PRODUCT_OWNED = "none — product-owned, reset to the release's definition on every"
            + " restart. Add this deployment's guidance as a custom memory or skill instead.";

    private final PromptMainRepository promptMainRepository;
    private final ToolMainRepository toolMainRepository;
    private final ResponseFormatMainRepository responseFormatMainRepository;
    private final PromptContentHelper promptContentHelper;
    private final AgentCustomContextService agentCustomContextService;
    private final ContextVersionResolver versionResolver;
    private final SeedOwnership seedOwnership;

    public GetContextHandler(PromptMainRepository promptMainRepository,
                             ToolMainRepository toolMainRepository,
                             ResponseFormatMainRepository responseFormatMainRepository,
                             PromptContentHelper promptContentHelper,
                             AgentCustomContextService agentCustomContextService,
                             ContextVersionResolver versionResolver,
                             SeedOwnership seedOwnership) {
        super(GetContextArgs.class);
        this.promptMainRepository = promptMainRepository;
        this.toolMainRepository = toolMainRepository;
        this.responseFormatMainRepository = responseFormatMainRepository;
        this.promptContentHelper = promptContentHelper;
        this.agentCustomContextService = agentCustomContextService;
        this.versionResolver = versionResolver;
        this.seedOwnership = seedOwnership;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.GET_CONTEXT.matches(toolName);
    }

    @Override
    public boolean concurrentSafe(String toolName) {
        return true;
    }

    @Override
    protected String handle(ToolState state, String toolName, GetContextArgs args) {
        String type = ListContextHandler.validateType(args.type());
        if (type == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    ListContextHandler.VALID_TYPES_MESSAGE);
        }
        if (args.name() == null || args.name().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'name' is required");
        }

        // node 간 전달 정보(versionId)는 graphState 단일 채널에서만 읽는다. async pool
        // 스레드라 ThreadLocal(ConsoleBranchContext)은 비어 있다 — null 이면 main fallback.
        Long versionId = state.getVersionId();
        String trimmedName = args.name().trim();

        String result = switch (type) {
            case "prompt" -> handlePrompt(state, trimmedName, args.description(), versionId);
            case "tool" -> handleTool(state, trimmedName, versionId);
            case "responseFormat" -> handleResponseFormat(state, trimmedName, versionId);
            case ListContextHandler.TYPE_MEMORY, ListContextHandler.TYPE_SKILL ->
                    handleCustom(type, trimmedName, versionId);
            default -> ToolResponse.error(ToolResponse.INTERNAL_ERROR, "unexpected type");
        };
        return result;
    }

    private String handlePrompt(ToolState state, String name, String description, Long versionId) {
        PromptLookup.Result found = PromptLookup.find(
                promptMainRepository, versionResolver.resolve(versionId), name, description);
        if (found.error() != null) {
            return found.error();
        }
        PromptMain main = found.main();

        String content = promptContentHelper.read(main.getId());
        String source = sourceOf(versionId);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("type", "prompt");
        data.put("name", main.getPromptName());
        data.put("description", main.getDescription());
        data.put("content", content);
        data.put("source", source);
        if (seedOwnership.ownsPrompt(main.getDescription())) {
            data.put("editable", PRODUCT_OWNED);
        }
        return ToolResponse.success(data);
    }

    /**
     * Branch 스코프면 오버레이 값으로 읽힌다 — 본문·켜짐 여부·적용 조건 셋 다. 여기서 main
     * 값을 보여주면 agent 가 Branch 에서 본 것과 실제로 실리는 것이 갈린다.
     *
     * <p>{@code name}/{@code when} 을 함께 돌려주는 것은 <b>읽기 전용</b>이다. 고칠 수 있는 것은
     * 본문뿐이지만, 무엇에 붙은 본문인지 모르면 agent 가 고쳐 쓸 수 없다.
     */
    private String handleCustom(String type, String name, Long versionId) {
        CustomContextLookup.Result found = CustomContextLookup.find(
                agentCustomContextService.list(versionId), type, name);
        if (found.error() != null) {
            return found.error();
        }
        AgentCustomContext item = found.item();

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("type", ListContextHandler.typeOf(item));
        data.putAll(ListContextHandler.toCustomItem(item));
        data.put("content", item.getBody());
        data.put("editable", "content");
        data.put("source", sourceOf(versionId));
        return ToolResponse.success(data);
    }

    private String handleTool(ToolState state, String name, Long versionId) {
        ToolMain main = toolMainRepository
                .findByVersionIdAndToolNameAndStatus(
                        versionResolver.resolve(versionId), name, PromptStatus.ACTIVE).orElse(null);
        if (main == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Tool not found: " + name);
        }

        String description = main.getDescription();
        String parameters = main.getParameters();
        String source = sourceOf(versionId);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("type", "tool");
        data.put("name", main.getToolName());
        data.put("description", description);
        data.put("content", parameters);
        data.put("source", source);
        if (seedOwnership.ownsTool(main.getToolName())) {
            data.put("editable", PRODUCT_OWNED);
        }
        return ToolResponse.success(data);
    }

    private String handleResponseFormat(ToolState state, String name, Long versionId) {
        ResponseFormatMain main = responseFormatMainRepository
                .findByVersionIdAndFormatNameAndStatus(
                        versionResolver.resolve(versionId), name, PromptStatus.ACTIVE).orElse(null);
        if (main == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "ResponseFormat not found: " + name);
        }

        String description = main.getDescription();
        String schema = main.getSchema();
        String source = sourceOf(versionId);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("type", "responseFormat");
        data.put("name", main.getFormatName());
        data.put("description", description);
        data.put("content", schema);
        data.put("source", source);
        if (seedOwnership.ownsResponseFormat(main.getFormatName())) {
            data.put("editable", PRODUCT_OWNED);
        }
        return ToolResponse.success(data);
    }

    private String sourceOf(Long versionId) {
        return versionResolver.isMain(versionId) ? "main" : "branch";
    }
}
