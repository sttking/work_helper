package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.ListContextArgs;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.repository.ResponseFormatMainRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.tool.NativeToolCoverage;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.context.ContextVersionResolver;
import lombok.extern.slf4j.Slf4j;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Slf4j
public class ListContextHandler extends AbstractToolHandler<ToolState, ListContextArgs> {

    /**
     * custom context가 같은 축에 있는 이유: 그것도 프롬프트에 실리는 텍스트이고 Branch 규율이
     * 나머지 셋과 같다. 자리를 나누면 "이 node 에 실제로 실리는 텍스트 전체"를 보려는 agent 가
     * 두 계열의 도구를 번갈아 불러야 한다.
     */
    static final String TYPE_MEMORY = "memory";
    static final String TYPE_SKILL = "skill";
    static final String TYPE_PROMPT = "prompt";

    private static final Set<String> VALID_TYPES = Set.of(
            TYPE_PROMPT, "tool", "responseFormat", TYPE_MEMORY, TYPE_SKILL);

    static final String VALID_TYPES_MESSAGE =
            "'type' must be one of: prompt, tool, responseFormat, memory, skill";

    // addContext·deleteContext 가 받는 type — tool·responseFormat 은 제품 소유라 만들거나 지울 자리가 없다.
    private static final Set<String> WRITABLE_TYPES = Set.of(TYPE_PROMPT, TYPE_MEMORY, TYPE_SKILL);

    static final String WRITABLE_TYPES_MESSAGE =
            "'type' must be one of: prompt, memory, skill. Tools and response formats are product-owned";

    private final PromptMainRepository promptMainRepository;
    private final ToolMainRepository toolMainRepository;
    private final ResponseFormatMainRepository responseFormatMainRepository;
    private final AgentCustomContextService agentCustomContextService;
    private final ContextVersionResolver versionResolver;
    private final NativeToolCoverage coverage;
    private final ContextScopeService contextScopeService;

    public ListContextHandler(PromptMainRepository promptMainRepository,
                              ToolMainRepository toolMainRepository,
                              ResponseFormatMainRepository responseFormatMainRepository,
                              AgentCustomContextService agentCustomContextService,
                              ContextVersionResolver versionResolver,
                              NativeToolCoverage coverage,
                              ContextScopeService contextScopeService) {
        super(ListContextArgs.class);
        this.contextScopeService = contextScopeService;
        this.promptMainRepository = promptMainRepository;
        this.toolMainRepository = toolMainRepository;
        this.responseFormatMainRepository = responseFormatMainRepository;
        this.agentCustomContextService = agentCustomContextService;
        this.versionResolver = versionResolver;
        this.coverage = coverage;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.LIST_CONTEXTS.matches(toolName);
    }

    @Override
    public boolean concurrentSafe(String toolName) {
        return true;
    }

    @Override
    protected String handle(ToolState state, String toolName, ListContextArgs args) {
        String type = validateType(args.type());
        if (type == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, VALID_TYPES_MESSAGE);
        }

        Long scope = versionResolver.resolve(state.getVersionId());
        List<Map<String, Object>> items = switch (type) {
            case TYPE_PROMPT -> {
                Map<String, Set<AgentType>> scopes = scopes(ContextScopeKind.PROMPT, scope);
                yield promptMainRepository
                        .findByVersionIdAndStatusOrderByPromptNameAsc(scope, PromptStatus.ACTIVE).stream()
                        .map(p -> toItem(p.getPromptName(), p.getDescription(),
                                ContextScopeService.scopeOf(scopes, p.getPromptName())))
                        .toList();
            }
            case "tool" -> toolMainRepository
                    .findByVersionIdAndStatusOrderByToolNameAsc(scope, PromptStatus.ACTIVE).stream()
                    .map(t -> toToolItem(t.getToolName(), t.getDescription()))
                    .toList();
            case "responseFormat" -> {
                Map<String, Set<AgentType>> scopes = scopes(ContextScopeKind.RESPONSE_FORMAT, scope);
                yield responseFormatMainRepository
                        .findByVersionIdAndStatusOrderByFormatNameAsc(scope, PromptStatus.ACTIVE).stream()
                        .map(r -> toItem(r.getFormatName(), r.getDescription(),
                                ContextScopeService.scopeOf(scopes, r.getFormatName())))
                        .toList();
            }
            // 꺼진 항목도 나온다 — 각 항목의 active 가 지금 실리고 있는지 말한다.
            case TYPE_MEMORY, TYPE_SKILL -> agentCustomContextService.list(state.getVersionId()).stream()
                    .filter(r -> kindMatches(type, r))
                    .map(ListContextHandler::toCustomItem)
                    .toList();
            default -> List.of();
        };

        return ToolResponse.success(Map.of("type", type, "items", items, "count", items.size()));
    }

    static String validateType(String type) {
        if (type == null || type.isBlank()) return null;
        String trimmed = type.trim();
        return VALID_TYPES.contains(trimmed) ? trimmed : null;
    }

    static String validateWritableType(String type) {
        String valid = validateType(type);
        return valid != null && WRITABLE_TYPES.contains(valid) ? valid : null;
    }

    static boolean kindMatches(String type, AgentCustomContext ctx) {
        return switch (type) {
            case TYPE_MEMORY -> ctx.getKind() == AgentCustomContextKind.MEMORY;
            case TYPE_SKILL -> ctx.getKind() == AgentCustomContextKind.SKILL;
            // 다른 type 이 여기로 잘못 오면 모든 kind 를 내지 말고 바로 드러나게 한다.
            default -> throw new IllegalStateException("Not a custom context type: " + type);
        };
    }

    static String typeOf(AgentCustomContext ctx) {
        return ctx.getKind() == AgentCustomContextKind.SKILL ? TYPE_SKILL : TYPE_MEMORY;
    }

    /**
     * custom context 항목은 다른 셋과 필드가 다르다 — 본문은 목록에 싣지 않는다(getContext 소관).
     *
     * <p>{@code active} 는 그 항목이 지금 실리고 있는지다.
     *
     * <p>getContext 상세도 이 모양 위에 본문을 얹는다 — 필드는 여기서만 고쳐야 목록과 상세가 갈리지 않는다.
     */
    static Map<String, Object> toCustomItem(AgentCustomContext ctx) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("name", ctx.getTitle());
        item.put("kind", ctx.getKind().name());
        item.put("when", ctx.getDescription());
        item.put("agentTypes", ctx.getAgentTypes() == null ? List.of()
                : ctx.getAgentTypes().stream().map(Enum::name).sorted().toList());
        item.put("nodes", nodesOf(ctx));
        item.put("active", ctx.isActive());
        return item;
    }

    /** 실릴 node 를 node 이름(sqlAgent)으로. 빈 배열은 그대로 "어디에도 안 실린다" 다. */
    static List<String> nodesOf(AgentCustomContext ctx) {
        if (ctx.getNodes() == null) {
            return List.of();
        }
        return ctx.getNodes().stream().map(n -> n.getNodeName()).toList();
    }

    /**
     * 도구 항목 — 도구에는 agentTypes 가 없다(어느 node 가 쓰는지는 node 배선이 정한다). 이상한 행에만
     * {@code handlerMissing} 을 싣는다 — 정상인 쪽에 항상 false 를 실으면 목록 전체가 그 키로 불어나면서
     * 정작 이상한 행이 묻힌다.
     */
    private Map<String, Object> toToolItem(String name, String description) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("name", name);
        item.put("description", description);
        if (coverage.isUnhandled(name)) {
            item.put("handlerMissing", true);
        }
        return item;
    }

    private Map<String, Set<AgentType>> scopes(ContextScopeKind kind, Long scope) {
        return contextScopeService.scopes(kind, scope);
    }

    private static Map<String, Object> toItem(String name, String description, Object agentTypes) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("name", name);
        item.put("description", description);
        item.put("agentTypes", agentTypes);
        return item;
    }
}
