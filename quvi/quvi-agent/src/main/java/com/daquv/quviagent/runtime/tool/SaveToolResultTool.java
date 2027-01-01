package com.daquv.quviagent.runtime.tool;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.toolscreen.ToolResultStore;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.Workspace;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * SaveToolResult — MCP 도구 하나를 불러, Tool Screen 이 받을 그대로의 결과를 작업 공간의 파일로 둔다. 모델이 읽는 글은 상한에서 잘리고
 * {@code structuredContent} 가 없어 결과의 모양을 말해 주지 못한다.
 *
 * <p>호출은 {@link ToolGate#callStructured} 를 지난다 — 신원·확인 카드·감사가 그 도구를 곧바로 부를 때와 같다.
 */
@Slf4j
public final class SaveToolResultTool implements ToolHandler {

    public static final String NAME = "SaveToolResult";

    private final ToolGate gate;
    private final Map<String, ToolScreenHandler.Target> targets;
    private final Workspace files;
    private final String userId;
    private final String sessionId;

    /** @param targets 모델이 보는 도구 이름 → 등록한 서버와 그 서버가 붙인 도구 이름 */
    public SaveToolResultTool(ToolGate gate, Map<String, ToolScreenHandler.Target> targets, Workspace files,
                              String userId, String sessionId) {
        this.gate = gate;
        this.targets = Map.copyOf(targets);
        this.files = files;
        this.userId = userId;
        this.sessionId = sessionId;
    }

    public static ToolDefinition definition() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("tool", Map.of("type", "string", "description", "The MCP tool to call, by the name you call it with"));
        props.put("arguments", Map.of("type", "object", "description", "That tool's own arguments"));
        props.put("name", Map.of("type", "string", "description", "File name ending in .json; the tool's name when left out"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("tool", "arguments"));
        schema.put("properties", props);
        return ToolDefinition.builder()
                .name(NAME)
                .description("Calls one MCP tool and saves its whole result as a JSON file {server, tool, input, content, "
                        + "structuredContent}, exactly what a Tool Screen of that tool is given; bytes of images, sounds "
                        + "and files are left out. For making a Tool Screen: read the file with Bash to learn the result's "
                        + "shape, and pass it as `preview` when attaching. The call is a real one, with the same "
                        + "confirmation as calling the tool itself, so pick one that only reads. The file is not under "
                        + "outputs/ and is not attached to the answer. Returns the file's name and the Tool Screen id")
                .parameters(schema)
                .build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    @SuppressWarnings("unchecked")
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        if (!(arguments.get("tool") instanceof String tool) || tool.isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "tool is required");
        }
        ToolScreenHandler.Target target = targets.get(tool);
        if (target == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "'" + tool + "' is not a tool of an attached MCP "
                    + "Server. Nothing was called.");
        }
        Object given = arguments.get("arguments");
        if (given != null && !(given instanceof Map<?, ?>)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "arguments is an object. Nothing was called.");
        }
        Map<String, Object> input = given == null ? Map.of() : (Map<String, Object>) given;
        String name = SessionWorkspaceService.sanitizeName(
                arguments.get("name") instanceof String s && !s.isBlank() ? s : target.tool() + ".json");
        if (!name.endsWith(".json")) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "name ends in .json. Nothing was called.");
        }
        ToolGate.Called called = gate.callStructured(control, toolCallId, tool, input);
        McpCallResult.Done served = called.served();
        if (served == null) {
            return called.text();
        }
        ObjectNode result = ToolResultStore.drawable(served.content(), served.structured());
        if (ToolResultStore.tooLarge(result)) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "The tool ran, but its result is over 1 MB. No "
                    + "Tool Screen draws such a result, and it was not saved. Ask for less with its arguments.");
        }
        ObjectNode file = JsonMappers.DEFAULT.createObjectNode().put("server", target.server()).put("tool", target.tool());
        file.set("input", JsonMappers.DEFAULT.<JsonNode>valueToTree(input));
        file.setAll(result);
        try {
            Workspace.Entry saved = files.writeResult(userId, sessionId, name,
                    JsonMappers.DEFAULT.writerWithDefaultPrettyPrinter().writeValueAsBytes(file));
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("name", saved.name());
            data.put("sizeBytes", saved.sizeBytes());
            data.put("toolScreenId", target.server() + "/" + target.tool());
            data.put("structuredContent", result.has("structuredContent"));
            return ToolResponse.success(data);
        } catch (IOException | RuntimeException e) {
            log.warn("a tool result could not be saved to the workspace: {}", e.getClass().getSimpleName());
            return ToolResponse.error(ToolResponse.FILE_WRITE_ERROR, "The tool ran, but its result could not be saved: "
                    + files.failureReason(e));
        }
    }
}
