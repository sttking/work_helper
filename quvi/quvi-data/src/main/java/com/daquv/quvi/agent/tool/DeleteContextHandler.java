package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.DeleteContextArgs;
import com.daquv.quvi.config.bootstrap.SeedOwnership;
import com.daquv.quvi.entity.AgentCustomContext;
import com.daquv.quvi.entity.PromptMain;
import com.daquv.quvi.repository.PromptMainRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.prompt.PromptManagementService;
import com.daquv.quvi.service.prompt.PromptWiredException;

import java.util.stream.Collectors;

/** 운영자 prompt 와 custom memory·skill 을 지운다. */
public class DeleteContextHandler extends AbstractToolHandler<ToolState, DeleteContextArgs> {

    private final PromptMainRepository promptMainRepository;
    private final PromptManagementService promptManagementService;
    private final AgentCustomContextService agentCustomContextService;
    private final SeedOwnership seedOwnership;

    public DeleteContextHandler(PromptMainRepository promptMainRepository,
                                PromptManagementService promptManagementService,
                                AgentCustomContextService agentCustomContextService,
                                SeedOwnership seedOwnership) {
        super(DeleteContextArgs.class);
        this.promptMainRepository = promptMainRepository;
        this.promptManagementService = promptManagementService;
        this.agentCustomContextService = agentCustomContextService;
        this.seedOwnership = seedOwnership;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.DELETE_CONTEXT.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, DeleteContextArgs args) {
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "No active semantic layer version. Select a DB and create a version first.");
        }
        String type = ListContextHandler.validateWritableType(args.type());
        if (type == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    ListContextHandler.WRITABLE_TYPES_MESSAGE + " and cannot be deleted here.");
        }
        if (args.name() == null || args.name().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'name' is required");
        }
        return ListContextHandler.TYPE_PROMPT.equals(type)
                ? deletePrompt(state, args.name().trim(), args.description())
                : deleteCustom(state, type, args, versionId);
    }

    private String deletePrompt(ToolState state, String name, String description) {
        String refused = EditContextHandler.branchWritePress(state);
        if (refused == null) refused = EditContextHandler.branchForWrite(state);
        if (refused != null) {
            return refused;
        }
        Long versionId = state.getVersionId();
        PromptLookup.Result found = PromptLookup.find(promptMainRepository, versionId, name, description);
        if (found.error() != null) {
            return found.error();
        }
        PromptMain main = found.main();
        if (seedOwnership.ownsPrompt(main.getDescription())) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Prompt '" + name + "' (description '"
                    + main.getDescription() + "') is product-owned and cannot be deleted.");
        }
        try {
            promptManagementService.deletePrompt(main.getId(), versionId);
        } catch (PromptWiredException wired) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "Prompt '" + name + "' (description '"
                    + main.getDescription() + "') is wired to node(s) "
                    + wired.nodes().stream().map(Enum::name).collect(Collectors.joining(", "))
                    + ". Wire another prompt to them first: EditContext area agentNodes (a card the person applies), or the"
                    + " operator does it in the admin Agent screen (Context menu, that node's prompt selector).");
        }
        return ToolResponse.success("Prompt (name=" + name + ", description=" + main.getDescription()
                + ") deleted on branch " + versionId);
    }

    private String deleteCustom(ToolState state, String type, DeleteContextArgs args, Long versionId) {
        String name = args.name().trim();
        CustomContextLookup.Result found = CustomContextLookup.find(
                agentCustomContextService.list(versionId), type, name);
        if (found.error() != null) {
            return found.error();
        }
        AgentCustomContext item = found.item();
        String refusedPress = EditContextHandler.branchWritePress(state);
        if (refusedPress != null) {
            return refusedPress;
        }
        CustomContextLookup.Result onBranch =
                EditContextHandler.onBranch(state, agentCustomContextService, type, item);
        if (onBranch.error() != null) {
            return onBranch.error();
        }
        item = onBranch.item();
        agentCustomContextService.deleteTrusted(item.getId());
        return ToolResponse.success("Custom context (name=" + item.getTitle() + ") deleted on branch "
                + state.getVersionId());
    }
}
