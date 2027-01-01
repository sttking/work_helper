package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.EditContextArgs;
import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.dto.context.PromptUpdateRequestDto;
import com.daquv.quvi.dto.context.ResponseFormatUpdateRequestDto;
import com.daquv.quvi.dto.context.ToolUpdateRequestDto;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.AgentCustomContextKind;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.entity.PromptStatus;
import com.daquv.quvi.entity.ResponseFormatMain;
import com.daquv.quvi.entity.ToolMain;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.repository.ResponseFormatMainRepository;
import com.daquv.quvi.repository.ToolMainRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.agentcustomcontext.CustomContextScope;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.prompt.PromptContentHelper;
import com.daquv.quvi.service.prompt.PromptManagementService;
import com.daquv.quvi.service.responseformat.ResponseFormatManagementService;
import com.daquv.quvi.service.tool.ToolManagementService;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class EditContextHandler extends AbstractToolHandler<ToolState, EditContextArgs> {

    /** 개인 소유를 고치거나 지운 결과 끝 — agent 가 사람에게 돌아갈 자리를 말할 수 있게 한다. */
    // 콘솔 자신의 Context 를 가리킨다 — chat 이 없는 배포에도 있는 자리다. chat 의 내 컨텍스트만 말하면 콘솔에서
    // 이 channel 밖, 때로는 없는 화면으로 사람을 보낸다.

    private final PromptMainRepository promptMainRepository;
    private final PromptManagementService promptManagementService;
    private final PromptContentHelper promptContentHelper;
    private final ToolMainRepository toolMainRepository;
    private final ToolManagementService toolManagementService;
    private final ResponseFormatMainRepository responseFormatMainRepository;
    private final ResponseFormatManagementService responseFormatManagementService;
    private final AgentCustomContextService agentCustomContextService;
    private final SeedOwnership seedOwnership;

    public EditContextHandler(PromptMainRepository promptMainRepository,
                              PromptManagementService promptManagementService,
                              PromptContentHelper promptContentHelper,
                              ToolMainRepository toolMainRepository,
                              ToolManagementService toolManagementService,
                              ResponseFormatMainRepository responseFormatMainRepository,
                              ResponseFormatManagementService responseFormatManagementService,
                              AgentCustomContextService agentCustomContextService,
                              SeedOwnership seedOwnership) {
        super(EditContextArgs.class);
        this.promptMainRepository = promptMainRepository;
        this.promptManagementService = promptManagementService;
        this.promptContentHelper = promptContentHelper;
        this.toolMainRepository = toolMainRepository;
        this.toolManagementService = toolManagementService;
        this.responseFormatMainRepository = responseFormatMainRepository;
        this.responseFormatManagementService = responseFormatManagementService;
        this.agentCustomContextService = agentCustomContextService;
        this.seedOwnership = seedOwnership;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.EDIT_CONTEXT.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, EditContextArgs args) {
        // versionId 는 진입 boundary 에서 이미 resolve 되거나 agent 가 연 Branch 로 옮겨져 ToolState 에
        // 실려온다 — 콘솔은 AgentExecutor(resolveActiveBranch)·CreateBranch, MCP 정방향은
        // McpServerToolService 가 직접 싣는다(그 경로엔 AgentExecutor 가 없다).
        // tool 은 pool 스레드에서 도므로
        // ThreadLocal(ConsoleBranchContext)은 비어 있다 — 절대 그걸 보지 말고 state 에서 읽는다
        // (runTest 와 동일 패턴: node 간 전달 정보는 graphState 단일 채널로).
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "No active semantic layer version. Select a DB and create a version first.");
        }

        String type = ListContextHandler.validateType(args.type());
        if (type == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    ListContextHandler.VALID_TYPES_MESSAGE);
        }

        String name = args.name();
        if (name == null || name.isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'name' is required");
        }

        if (ListContextHandler.TYPE_MEMORY.equals(type) || ListContextHandler.TYPE_SKILL.equals(type)) {
            return editCustom(state, type, name.trim(), args);
        }

        // 읽어도 고칠 수 없다 — 읽기를 시키기 전에 돌려보낸다.
        if (args.newName() != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "newName is only for type=memory/skill. A prompt, tool or responseFormat keeps its name —"
                            + " nodes are wired to it by name.");
        }
        String owned = productOwned(type, name.trim(), args.description());
        if (owned != null) {
            return owned;
        }

        if ("responseFormat".equals(type) && args.description() != null && !args.description().isBlank()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "description is only editable for type=tool. "
                            + "ResponseFormat description is not sent to LLM context.");
        }

        // 옛 스키마가 이 인자를 광고하는 배포가 남아 있다 — 조용히 버리면 "고쳤다는데 그대로" 다.
        if (args.agentTypes() != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "agentTypes is not edited by this tool. " + agentTypesPlace(type));
        }

        String refused = branchWritePress(state);
        if (refused == null) refused = branchForWrite(state);
        if (refused != null) {
            return refused;
        }
        versionId = state.getVersionId();
        String error = switch (type) {
            case "prompt" -> editPrompt(name.trim(), args.description(), args.content(), versionId);
            case "tool" -> editTool(name.trim(), args.description(), args.content(), versionId);
            case "responseFormat" -> editResponseFormat(name.trim(), args.content(), versionId);
            default -> ToolResponse.error(ToolResponse.INTERNAL_ERROR, "unexpected type");
        };
        if (error != null) {
            return error;
        }

        return updated("Context (type=" + type + ", name=" + name.trim() + ") updated");
    }

    // 도구는 agent 태그가 없고 node 배선이 쓰는 자리를 정한다. prompt·응답 형식 태그는 그 목록의 filter 만 쓰므로
    // 그 목록에서 고친다 — 한 문장으로 합치면 prompt 를 node 의 Tools card 로 보낸다.
    private static String agentTypesPlace(String type) {
        return switch (type) {
            case "tool" -> "Which node uses a tool is node wiring: EditContext area agentNodes raises it as a card"
                    + " the person applies, beside the admin Agent screen (Context menu, that node's Tools card)."
                    + " Drop the argument; pass description or content to change the tool itself.";
            case "prompt" -> "Which agents a prompt is tagged for is set on the Branch: EditContext area agentTags"
                    + " raises it as a card the person applies, beside the admin Agent screen's prompt list (Context"
                    + " menu, All prompts tab)."
                    + " Drop the argument; pass description or content to change the prompt itself.";
            default -> "Which agents a response format is tagged for is set on the Branch: EditContext area"
                    + " agentTags raises it as a card the person applies, beside the admin Agent screen's response"
                    + " format list (Context menu, Response formats tab)."
                    + " Drop the argument; pass content to change the response format itself.";
        };
    }

    // 저장본과 같은 제출은 쓰지 않고 거부하며 지금 값을 echo 한다 — Semantic Layer 편집과 같다. 성공이라 답하면 agent 는
    // 진척이 없는 줄 모르고, 지금 값을 못 보면 제출이 저장본과 같은 줄 모른 채 같은 호출을 되풀이한다.
    private static String noOp(String what, Map<String, String> current) {
        StringBuilder message = new StringBuilder("No change applied — the submitted values already match the saved ")
                .append(what).append(" (nothing was written). If the text you intend to add/remove is not present"
                        + " below, you are likely editing a different item. If it is already correct, do NOT"
                        + " re-submit the same edit — investigate elsewhere.");
        current.forEach((label, value) -> message.append("\n--- current ").append(label).append(" ---\n")
                .append(value == null ? "" : value));
        return ToolResponse.error(ToolResponse.NO_OP_EDIT, message.toString());
    }

    private static String updated(String message) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", message);
        return ToolResponse.success(data);
    }

    /** custom context 수정 — 이름·본문과, skill 이면 적용 조건. 켜짐 여부는 사람이 자기 창구에서 정한다. */
    private String editCustom(ToolState state, String type, String name, EditContextArgs args) {
        Long versionId = state.getVersionId();
        CustomContextLookup.Result found = CustomContextLookup.find(
                agentCustomContextService.list(versionId), type, name);
        if (found.error() != null) {
            return found.error();
        }
        AgentCustomContext item = found.item();

        // 실릴 자리는 만든 뒤에는 그 항목을 쓰는 화면이 고친다 — 어느 agent 가 무엇을 싣는가를 한 자리에서 보이려고.
        if (args.agentTypes() != null || args.nodes() != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "Where a memory/skill loads (agentTypes, nodes) is set only when it is created; this tool"
                            + " does not change it afterwards. " + placementScreen(item) + " Drop the argument.");
        }

        boolean skill = item.getKind() == AgentCustomContextKind.SKILL;
        boolean hasContent = args.content() != null && !args.content().isBlank();
        boolean hasDescription = args.description() != null && !args.description().isBlank();
        String newName = args.newName() == null || args.newName().isBlank() ? null : args.newName().trim();
        boolean renaming = newName != null && !newName.equals(item.getTitle());
        if (hasDescription && !skill) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "A memory has no trigger condition — it is loaded on every question. Drop 'description'.");
        }
        // 지금 이름과 같은 newName 도 고칠 값을 실은 호출이다 — 아래 no-op 으로 보내 저장본을 echo 한다.
        if (!hasContent && !hasDescription && newName == null) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT,
                    "Nothing to change. For type=memory pass 'content' or 'newName'; for type=skill pass 'content',"
                            + " 'description' (trigger condition), 'newName', or any of them together.");
        }

        boolean contentChanged = hasContent && !args.content().equals(item.getBody());
        boolean descriptionChanged = hasDescription && !args.description().trim().equals(item.getDescription());
        if (!contentChanged && !descriptionChanged && !renaming) {
            Map<String, String> current = new LinkedHashMap<>();
            current.put("name", item.getTitle());
            if (skill) current.put("description (trigger condition)", item.getDescription());
            current.put("content", item.getBody());
            return noOp(skill ? "skill" : "memory", current);
        }

        String refusedPress = branchWritePress(state);
        if (refusedPress != null) {
            return refusedPress;
        }
        CustomContextLookup.Result onBranch = onBranch(state, agentCustomContextService, type, item);
        if (onBranch.error() != null) {
            return onBranch.error();
        }
        item = onBranch.item();
        versionId = state.getVersionId();

        // 넘기지 않은 쪽은 지금 값을 그대로 다시 쓴다.
        String body = hasContent ? args.content() : item.getBody();
        String description = hasDescription ? args.description().trim() : item.getDescription();
        if (renaming) {
            agentCustomContextService.updateContentTrusted(item.getId(), newName, body, description);
        } else {
            agentCustomContextService.updateContentTrusted(item.getId(), body, description);
        }

        List<String> what = new ArrayList<>();
        if (renaming) what.add("name (now '" + newName + "')");
        if (contentChanged) what.add("body");
        if (descriptionChanged) what.add("trigger condition");
        return updated("Custom context (name=" + item.getTitle() + ") " + String.join(", ", what)
                + " updated on branch " + versionId);
    }

    /**
     * 이 도구의 카드는 영역(area)에만 선다 — 누름으로 온 호출이 카드 없이 Branch 에 쓰는 것을 겨누면 그 누름은 이 쓰기를 본 것이
     * 아니다.
     *
     * @return 거절 응답, 누름이 아니면 null
     */
    static String branchWritePress(ToolState state) {
        if (!state.isConfirmCardApply()) return null;
        return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                "Prompts, tools, response formats and memory/skill are changed on the Branch without a card;"
                        + " a confirmation card changes only an area.");
    }

    /** Branch 에 쓸 자리를 마련한다 — 마련하지 못하면 그 거절 응답. 마련한 뒤 state 의 versionId 가 쓸 Branch 다. */
    static String branchForWrite(ToolState state) {
        String required = state.branchRequired();
        if (required != null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, required);
        }
        state.beforeBranchWrite();
        return null;
    }

    /** 찾은 항목을 쓸 Branch 의 같은 항목으로 바꾼다. */
    static CustomContextLookup.Result onBranch(ToolState state, AgentCustomContextService service,
                                               String type, AgentCustomContext item) {
        Long before = state.getVersionId();
        String refused = branchForWrite(state);
        if (refused != null) {
            return CustomContextLookup.Result.error(refused);
        }
        if (Objects.equals(before, state.getVersionId())) {
            return CustomContextLookup.Result.of(item);
        }
        // fork 가 새 Branch 로 옮겼다 — 찾은 행은 main 의 것이라 그 Branch 의 사본을 다시 찾는다.
        return CustomContextLookup.find(service.list(state.getVersionId()), type, item.getTitle());
    }

    // 화면마다 쓰는 항목이 하나다 — 다른 화면을 가리키면 그 화면에 그 항목이 보이지 않는다(Semantic Context).
    private static String placementScreen(AgentCustomContext item) {
        boolean semantic = SemanticContexts.isItem(item, new CustomContextScope(item.getAgentTypes(), item.getNodes()));
        String where = semantic ? "the Semantic Layer screen's Semantic Context tab"
                : "the admin Agent screen (Context menu, Custom context)";
        return "It is the Branch's wiring: EditContext area "
                + (semantic ? "semanticContext" : "customContext") + " raises it as a card a person applies on that"
                + " Branch, beside " + where + ".";
    }

    /**
     * 제품 소유면 거절 응답, 아니면 null. prompt 는 description 을 안 넘겼으면 여기서 판정하지 못하고 행을 찾은 뒤
     * 다시 묻는다.
     */
    private String productOwned(String type, String name, String description) {
        String what = switch (type) {
            case "tool" -> seedOwnership.ownsTool(name) ? "Tool '" + name + "'" : null;
            case "responseFormat" -> seedOwnership.ownsResponseFormat(name) ? "ResponseFormat '" + name + "'" : null;
            case "prompt" -> seedOwnership.ownsPrompt(description)
                    ? "Prompt '" + name + "' (description '" + description + "')" : null;
            default -> null;
        };
        if (what == null) {
            return null;
        }
        return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, what + " is product-owned: every restart resets it"
                + " to the release's definition, so it cannot be edited. Put this deployment's guidance in a"
                + " custom memory or skill (type=memory/skill)"
                + ("prompt".equals(type) ? ", or ask the operator to create a prompt under a description that does"
                        + " not start with '" + SeedOwnership.RESERVED_PREFIX + "' and wire it to the node." : "."));
    }

    /** 거부 응답, 고쳤으면 null. */
    private String editPrompt(String name, String description, String content, Long versionId) {
        // 본문 없이 오면 아래 저장 헬퍼가 던져 INTERNAL_ERROR 로 나간다 — agent 에게는 자기 인자가
        // 모자랐다는 뜻인데 그 코드로는 그걸 알 수 없다.
        if (content == null) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT,
                    "Nothing to change. For type=prompt pass 'content'"
                            + " ('description' only picks which prompt to edit).");
        }
        PromptLookup.Result found = PromptLookup.find(promptMainRepository, versionId, name, description);
        if (found.error() != null) {
            return found.error();
        }
        PromptMain main = found.main();
        String owned = productOwned("prompt", name, main.getDescription());
        if (owned != null) {
            return owned;
        }

        String stored = promptContentHelper.read(main.getId());
        if (content.equals(stored)) {
            Map<String, String> current = new LinkedHashMap<>();
            current.put("name", main.getPromptName());
            current.put("description", main.getDescription());
            current.put("content", stored);
            return noOp("prompt", current);
        }

        PromptUpdateRequestDto dto = new PromptUpdateRequestDto();
        dto.setContent(content);
        promptManagementService.updatePrompt(main.getId(), dto, versionId);
        return null;
    }

    /**
     * <b>고칠 값이 하나도 없으면 성공이라 하지 않는다.</b> 아래 서비스는 null 필드를 건너뛰므로
     * 빈 요청도 예외 없이 지나가는데, 그러면 아무것도 안 바뀐 호출이 "수정했다"로 돌아간다. 그 응답을
     * 받은 agent 는 사용자에게 완료를 알리고, 값은 그대로다 — 이 domain 의 실패는 예외가 아니라 침묵이다.
     */
    private String editTool(String name, String description, String content, Long versionId) {
        if (description == null && content == null) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT,
                    "Nothing to change. For type=tool pass at least one of: description,"
                            + " content (parameters JSON).");
        }

        ToolMain main = toolMainRepository
                .findByVersionIdAndToolNameAndStatus(versionId, name, PromptStatus.ACTIVE).orElse(null);
        if (main == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Tool not found: " + name);
        }

        if ((description == null || description.equals(main.getDescription()))
                && (content == null || content.equals(main.getParameters()))) {
            Map<String, String> current = new LinkedHashMap<>();
            current.put("name", main.getToolName());
            current.put("description", main.getDescription());
            current.put("content (parameters JSON)", main.getParameters());
            return noOp("tool", current);
        }

        ToolUpdateRequestDto dto = new ToolUpdateRequestDto();
        if (description != null) dto.setDescription(description);
        if (content != null) dto.setParameters(content);
        toolManagementService.updateTool(main.getId(), dto, versionId);
        return null;
    }

    private String editResponseFormat(String name, String content, Long versionId) {
        if (content == null) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT,
                    "Nothing to change. For type=responseFormat pass 'content' (schema JSON).");
        }
        ResponseFormatMain main = responseFormatMainRepository
                .findByVersionIdAndFormatNameAndStatus(versionId, name, PromptStatus.ACTIVE)
                .orElse(null);
        if (main == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "ResponseFormat not found: " + name);
        }

        if (content.equals(main.getSchema())) {
            Map<String, String> current = new LinkedHashMap<>();
            current.put("name", main.getFormatName());
            current.put("content (schema JSON)", main.getSchema());
            return noOp("response format", current);
        }

        ResponseFormatUpdateRequestDto dto = new ResponseFormatUpdateRequestDto();
        dto.setSchema(content);
        responseFormatManagementService.updateResponseFormat(main.getId(), dto, versionId);
        return null;
    }
}
