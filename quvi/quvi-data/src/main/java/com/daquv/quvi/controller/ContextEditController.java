package com.daquv.quvi.controller;

import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.agentcustomcontext.UniverseCustomContextCreateRequest;
import com.daquv.quvi.dto.agentcustomcontext.UniverseCustomContextScopeRequest;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.context.ContextEditView;
import com.daquv.quvi.dto.context.AgentTypesRequest;
import com.daquv.quvi.dto.context.PromptSearchConditionDto;
import com.daquv.quvi.dto.context.PromptCreateRequestDto;
import com.daquv.quvi.dto.context.PromptResponseDto;
import com.daquv.quvi.dto.context.PromptUpdateRequestDto;
import com.daquv.quvi.dto.context.ResponseFormatResponseDto;
import com.daquv.quvi.dto.context.ResponseFormatUpdateRequestDto;
import com.daquv.quvi.dto.context.ToolResponseDto;
import com.daquv.quvi.dto.context.ToolUpdateRequestDto;
import com.daquv.quvi.dto.sl.SavedWithCitationWarnings;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.agentcustomcontext.CustomContextNodes;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScope;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScopes;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.agent.ContextScopeKind;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.prompt.PromptManagementService;
import com.daquv.quvi.service.responseformat.ResponseFormatManagementService;
import com.daquv.quvi.service.sl.SavedTextCitationWarnings;
import com.daquv.quvi.service.context.ContextVersionResolver;
import com.daquv.quvi.service.tool.NativeToolDefaults;
import com.daquv.quvi.service.tool.ToolManagementService;
import com.daquv.quvi.service.tooltuning.ToolTuning;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 운영자가 context 를 고치는 browser 창구 — prompt · tool · response format · universe 소유 custom context.
 * admin agent 가 같은 일을 하는 다른 channel 의 창구다.
 *
 * <p>판단은 여기 없다. version 쓰기 게이트(main 은 못 고친다)와 seed 행 거부는 각 management service 가 한다 —
 * 이 표면에서 다시 검사하면 창구마다 규칙이 갈린다.
 *
 * <p>⛔ 배선(어느 node 가 무엇을 쓰는가)은 여기 없다. 그것은 version 밖의 값이라 {@code /agent-nodes} 가 진다.
 */
@RestController
@RequestMapping("/context")
@RequiredArgsConstructor
public class ContextEditController {

    // 한 version 의 prompt 는 수십 개다. 화면이 node 하나의 변형을 고르려고 전량을 받는다.
    private static final int PROMPT_PAGE = 1000;

    private final PromptManagementService promptService;
    private final ToolManagementService toolService;
    private final ResponseFormatManagementService responseFormatService;
    private final AgentCustomContextService customContextService;
    private final ContextScopeService contextScopeService;
    private final ContextVersionResolver versionResolver;
    private final SeedOwnership seedOwnership;
    private final NativeToolDefaults nativeToolDefaults;
    private final UniverseScopeGuard scopeGuard;
    private final ToolTuningService toolTuningService;
    private final SemanticContexts semanticContexts;
    private final CustomContextScopes customContextScopes;
    private final SavedTextCitationWarnings citationWarnings;

    // ── prompt ──

    /** @param name nullable. 주면 그 이름(= node 의 contextName)의 변형만 */
    @GetMapping("/prompts")
    public ResponseEntity<SuccessResponse<List<ContextEditView.Prompt>>> prompts(
            @RequestParam(required = false) Long versionId,
            @RequestParam(required = false) String name) {
        readGuard(versionId);
        List<ContextEditView.Prompt> rows = promptService
                .getPrompts(new PromptSearchConditionDto(name), PageRequest.of(0, PROMPT_PAGE), versionId)
                .stream()
                // 검색은 부분 일치다 — sql_agent 를 찾으면 sql_agent_x 도 온다.
                .filter(p -> name == null || name.isBlank() || name.equals(p.getName()))
                .map(this::prompt)
                .toList();
        return ok(rows);
    }

    @PostMapping("/prompts")
    public ResponseEntity<SuccessResponse<ContextEditView.Prompt>> createPrompt(
            @RequestParam(required = false) Long versionId,
            @RequestBody PromptCreateRequestDto request) {
        guard(versionId);
        // agentTypes 는 prompt 이름 단위로 version 에 하나다 — 새 행을 만들며 받은 값으로 쓰면 같은 이름의
        // prompt 전부의 태그가 바뀐다. 지금 값을 그대로 넘긴다.
        request.setAgentTypes(contextScopeService.scopeOf(ContextScopeKind.PROMPT,
                        versionResolver.resolve(versionId), request.getPromptName())
                .stream().map(Enum::name).toList());
        return ok(prompt(promptService.createPrompt(request, versionId)));
    }

    /** 본문만 고친다. description 은 배선이 이 행을 가리키는 이름이라 여기서 바꾸지 않는다. */
    @PostMapping("/prompts/{promptId}")
    public ResponseEntity<SuccessResponse<ContextEditView.Prompt>> updatePrompt(
            @PathVariable Long promptId,
            @RequestParam(required = false) Long versionId,
            @RequestBody Map<String, String> body) {
        guard(versionId);
        PromptUpdateRequestDto dto = new PromptUpdateRequestDto();
        dto.setContent(requireText(body.get("content"), "content"));
        return ok(prompt(promptService.updatePrompt(promptId, dto, versionId)));
    }

    @PostMapping("/prompts/{promptId}/delete")
    public ResponseEntity<SuccessResponse<Void>> deletePrompt(
            @PathVariable Long promptId,
            @RequestParam(required = false) Long versionId) {
        guard(versionId);
        promptService.deletePrompt(promptId, versionId);
        return ok(null);
    }

    /**
     * 계약: 값은 prompt 이름 단위라 같은 이름의 변형 전부가 함께 바뀐다. seed 행도 고칠 수 있다 — 기동이 되돌리는 것은
     * 행의 본문이고, 태그는 version 의 배선 쪽 값이다.
     */
    @PostMapping("/prompts/{promptId}/agent-types")
    public ResponseEntity<SuccessResponse<ContextEditView.Prompt>> updatePromptAgentTypes(
            @PathVariable Long promptId,
            @RequestParam(required = false) Long versionId,
            @RequestBody AgentTypesRequest body) {
        guard(versionId);
        promptService.updateAgentTypesOnly(promptId, requireAgentTypes(body), versionId);
        return ok(prompt(promptService.getPromptById(promptId, versionId)));
    }

    // ── tool ──

    @GetMapping("/tools")
    public ResponseEntity<SuccessResponse<List<ContextEditView.Tool>>> tools(
            @RequestParam(required = false) Long versionId) {
        readGuard(versionId);
        return ok(toolService.getAllActiveTools(versionId).stream()
                .map(this::tool)
                .toList());
    }

    /** 넘기지 않은 칸은 그대로 둔다. 둘 다 비면 거절이다 — 아무것도 안 바뀐 호출을 성공으로 돌려보내지 않는다. */
    @PostMapping("/tools/{toolId}")
    public ResponseEntity<SuccessResponse<ContextEditView.Tool>> updateTool(
            @PathVariable Long toolId,
            @RequestParam(required = false) Long versionId,
            @RequestBody Map<String, String> body) {
        guard(versionId);
        String description = body.get("description");
        String parameters = body.get("parameters");
        if (description == null && parameters == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Nothing to change: pass description or parameters.");
        }
        ToolUpdateRequestDto dto = new ToolUpdateRequestDto();
        dto.setDescription(description);
        dto.setParameters(parameters);
        return ok(tool(toolService.updateTool(toolId, dto, versionId)));
    }

    // ── tool tuning ──

    /** 그 Branch 에 저장된 Tool Tuning. versionId 가 main 이거나 없으면 비어 있다 — main 에는 칸이 없다. */
    @GetMapping("/tool-tuning")
    public ResponseEntity<SuccessResponse<ToolTuning>> toolTuning(@RequestParam(required = false) Long versionId) {
        readGuard(versionId);
        return ok(toolTuningService.current(versionId));
    }

    /**
     * 통째로 바꾼다. 쓸 수 있는 Branch 만 받는다 — main·PR 이 열린 Branch 는 거절이다(version 쓰기 게이트). versionId 가 없으면
     * main 으로 풀어 같은 거절을 낸다: 다른 context 쓰기처럼 화면이 그 거절을 받아 Branch 를 판다.
     */
    @PostMapping("/tool-tuning")
    public ResponseEntity<SuccessResponse<ToolTuning>> replaceToolTuning(
            @RequestParam(required = false) Long versionId,
            @RequestBody ToolTuning body) {
        guard(versionId);
        Long target = versionResolver.resolve(versionId);
        toolTuningService.replace(target, body);
        return ok(toolTuningService.read(target));
    }

    // ── response format ──

    @GetMapping("/response-formats")
    public ResponseEntity<SuccessResponse<List<ContextEditView.ResponseFormat>>> responseFormats(
            @RequestParam(required = false) Long versionId) {
        readGuard(versionId);
        return ok(responseFormatService.getAllActiveResponseFormats(versionId).stream()
                .map(this::responseFormat)
                .toList());
    }

    @PostMapping("/response-formats/{formatId}")
    public ResponseEntity<SuccessResponse<ContextEditView.ResponseFormat>> updateResponseFormat(
            @PathVariable Long formatId,
            @RequestParam(required = false) Long versionId,
            @RequestBody Map<String, String> body) {
        guard(versionId);
        ResponseFormatUpdateRequestDto dto = new ResponseFormatUpdateRequestDto();
        dto.setSchema(requireText(body.get("schema"), "schema"));
        return ok(responseFormat(responseFormatService.updateResponseFormat(formatId, dto, versionId)));
    }

    /** 계약: {@link #updatePromptAgentTypes} 와 같다 — seed 행도 고칠 수 있다. */
    @PostMapping("/response-formats/{formatId}/agent-types")
    public ResponseEntity<SuccessResponse<ContextEditView.ResponseFormat>> updateResponseFormatAgentTypes(
            @PathVariable Long formatId,
            @RequestParam(required = false) Long versionId,
            @RequestBody AgentTypesRequest body) {
        guard(versionId);
        responseFormatService.updateAgentTypesOnly(formatId, requireAgentTypes(body), versionId);
        return ok(responseFormat(responseFormatService.getResponseFormatById(formatId, versionId)));
    }

    // ── universe 소유 custom context ──

    @GetMapping("/custom-context")
    public ResponseEntity<SuccessResponse<List<AgentCustomContext>>> customContext(
            @RequestParam(required = false) Long versionId) {
        readGuard(versionId);
        return ok(universeItems(versionId));
    }

    @PostMapping("/custom-context")
    public ResponseEntity<SuccessResponse<SavedWithCitationWarnings<AgentCustomContext>>> createCustomContext(
            @RequestParam(required = false) Long versionId,
            @RequestBody UniverseCustomContextCreateRequest request) {
        guard(versionId);
        requireNotSemanticContext(new CustomContextScope(request.agentTypes(), request.nodes()));
        AgentCustomContext created = customContextService.create(request.kind(),
                request.title(), request.description(), request.body(), request.priority(), versionId,
                // 빈 집합은 service 가 거부한다 — 안 적은 것(null)만 기본값 NL2SQL 이다.
                enumSetOrNull(request.agentTypes(), AgentType.class),
                // 비면 service 가 거부한다 — 빈 node 를 "전부" 로 접어 주지 않는다.
                request.nodes() == null || request.nodes().isEmpty()
                        ? CustomContextNodes.none() : EnumSet.copyOf(request.nodes()));
        return ok(new SavedWithCitationWarnings<>(created, citationWarnings.of(created.getVersionId(), null,
                customContextService.readBody(created.getId()), null)));
    }

    /** 등록·범위 편집 화면이 node 를 고르게 할 후보 — agent 마다 custom context 를 받는 node 와 skill 을 당길 수 있는지. */
    @GetMapping("/custom-context/nodes")
    public ResponseEntity<SuccessResponse<List<AgentCustomContextService.NodeOption>>> customContextNodes() {
        AuthContext.requireCurationReader();
        return ok(AgentCustomContextService.nodeOptions());
    }

    /**
     * 실릴 자리(agent·node)를 바꾼다. 이 값은 version 배선이라 branch 에서 고치고 merge 로 main 에 오른다 — active
     * main 이면 {@link CustomContextScopes#set} 이 거절한다.
     *
     * @param body {@code agentTypes}(nullable, 그대로) · {@code nodes}(nullable, 그대로). 빈 배열은 둘 다 거부된다
     */
    @PostMapping("/custom-context/{id}/scope")
    public ResponseEntity<SuccessResponse<ContextEditView.ActiveResult>> updateCustomContextScope(
            @PathVariable Long id,
            @RequestParam(required = false) Long versionId,
            @RequestBody UniverseCustomContextScopeRequest body) {
        guard(versionId);
        AgentCustomContext item = requireUniverseItem(id, versionId);
        CustomContextScope current = customContextScopes.of(item);
        requireNotSemanticContext(new CustomContextScope(
                body.agentTypes() == null || body.agentTypes().isEmpty() ? current.agentTypes() : body.agentTypes(),
                body.nodes() == null || body.nodes().isEmpty() ? current.nodes() : body.nodes()));
        customContextService.updateScope(id, enumSetOrNull(body.agentTypes(), AgentType.class),
                enumSetOrNull(body.nodes(), NodeType.class));
        return ok(new ContextEditView.ActiveResult(List.of()));
    }

    /** @param body {@code title}(nullable, 이름 바꾸기) · {@code body} · {@code description}(skill 의 적용 조건) */
    @PostMapping("/custom-context/{id}/content")
    public ResponseEntity<SuccessResponse<SavedWithCitationWarnings<Void>>> updateCustomContext(
            @PathVariable Long id,
            @RequestParam(required = false) Long versionId,
            @RequestBody Map<String, String> body) {
        guard(versionId);
        AgentCustomContext item = requireUniverseItem(id, versionId);
        customContextService.updateContent(id, body.get("title"), body.get("body"), body.get("description"));
        return ok(new SavedWithCitationWarnings<>(null, citationWarnings.of(item.getVersionId(), item.getBody(),
                customContextService.readBody(id), null)));
    }

    @PostMapping("/custom-context/{id}/active")
    public ResponseEntity<SuccessResponse<ContextEditView.ActiveResult>> setCustomContextActive(
            @PathVariable Long id,
            @RequestParam(required = false) Long versionId,
            @RequestBody Map<String, Boolean> body) {
        guard(versionId);
        requireUniverseItem(id, versionId);
        return ok(new ContextEditView.ActiveResult(
                customContextService.setActive(id, Boolean.TRUE.equals(body.get("active")))));
    }

    @PostMapping("/custom-context/{id}/delete")
    public ResponseEntity<SuccessResponse<Void>> deleteCustomContext(
            @PathVariable Long id,
            @RequestParam(required = false) Long versionId) {
        guard(versionId);
        requireUniverseItem(id, versionId);
        customContextService.delete(id);
        return ok(null);
    }

    // ── 공통 ──

    private void guard(Long versionId) {
        AuthContext.requireUniverseAdminAccess();
        if (versionId != null) {
            scopeGuard.requireVersion(versionId);
        }
    }

    // Agent 화면을 여는 사람 전부가 읽는다 — 화면은 열리는데 목록이 403 이면 그 화면의 Decision Training 탭이 빈다.
    private void readGuard(Long versionId) {
        AuthContext.requireCurationReader();
        if (versionId != null) {
            scopeGuard.requireVersion(versionId);
        }
    }

    private List<AgentCustomContext> universeItems(Long versionId) {
        return customContextService.list(versionId);
    }

    // id 하나로 지목하면 다른 Universe 의 행에도 닿는다 — 지금 보고 있는 version 의 universe 소유 목록 안에 있어야 한다.
    // Semantic Context 는 Semantic Layer 화면이 유일한 쓰기 자리다 — 여기서 받으면 그쪽 검사(SQL_AGENT 빼기 거절 등)를 건너뛴다.
    private AgentCustomContext requireUniverseItem(Long id, Long versionId) {
        AgentCustomContext item = universeItems(versionId).stream().filter(i -> id.equals(i.getId())).findFirst()
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        if (semanticContexts.isItem(item)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, SEMANTIC_CONTEXT_ELSEWHERE);
        }
        return item;
    }

    // 이 자리에서 만들거나 옮긴 항목이 Semantic Context 가 되면 그 검사 없이 들어간다 — SQL_AGENT 에 실리는 자리는 받지 않는다.
    private static void requireNotSemanticContext(CustomContextScope scope) {
        if (SemanticContexts.isItem(AgentCustomContextOwnerType.UNIVERSE, scope)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, SEMANTIC_CONTEXT_ELSEWHERE);
        }
    }

    private static final String SEMANTIC_CONTEXT_ELSEWHERE =
            "Semantic Context is edited on the Semantic Layer screen's Semantic Context tab.";

    private static Set<AgentType> requireAgentTypes(AgentTypesRequest body) {
        if (body == null || body.agentTypes() == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "agentTypes is required — pass [] for universal");
        }
        return enumSetOrNull(body.agentTypes(), AgentType.class);
    }

    // EnumSet.copyOf 는 빈 컬렉션을 거부해 type 을 따로 받는다. null 은 "그대로" 로 service 에 넘긴다.
    private static <E extends Enum<E>> Set<E> enumSetOrNull(Collection<E> values, Class<E> type) {
        if (values == null) {
            return null;
        }
        return values.isEmpty() ? EnumSet.noneOf(type) : EnumSet.copyOf(values);
    }

    private ContextEditView.Prompt prompt(PromptResponseDto p) {
        return new ContextEditView.Prompt(p.getPromptId(), p.getName(), p.getDescription(), p.getContent(),
                seedOwnership.ownsPrompt(p.getDescription()), p.getAgentTypes());
    }

    private ContextEditView.Tool tool(ToolResponseDto t) {
        return new ContextEditView.Tool(t.getId(), t.getToolName(), t.getDescription(), t.getParameters(),
                seedOwnership.ownsTool(t.getToolName()), nativeToolDefaults.categoryOf(t.getToolName()),
                t.isHandlerMissing());
    }

    private ContextEditView.ResponseFormat responseFormat(ResponseFormatResponseDto r) {
        return new ContextEditView.ResponseFormat(r.getId(), r.getFormatName(), r.getDescription(), r.getSchema(),
                seedOwnership.ownsResponseFormat(r.getFormatName()), r.getAgentTypes());
    }

    private static String requireText(String value, String field) {
        if (value == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, field + " is required");
        }
        return value;
    }

    private static <T> ResponseEntity<SuccessResponse<T>> ok(T data) {
        return ResponseEntity.ok(SuccessResponse.success(data));
    }
}
