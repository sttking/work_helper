package com.daquv.quviagent.runtime.tool;

import java.util.function.BooleanSupplier;

import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.relay.ResultImages;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.workspace.WorkspaceImages;

/**
 * MCP 도구 결과의 그림을 그 iteration 의 도구 결과 뒤 user 메시지로 모델에게 보인다 — Bash 의 {@code view} 와 같은 자리다.
 *
 * @param admitted 이 턴의 사람에게 그림이 열렸고 모델이 그림을 받는가. 그림이 온 결과에서만 묻는다 — 처음 묻는 모델은 provider 에
 *                 한 번 물어 기다린다
 */
public record ToolImages(BooleanSupplier admitted) {

    public static final ToolImages NONE = new ToolImages(() -> false);

    /** @return 이 턴의 모델이 {@code image} 를 다음 메시지에서 보는가 */
    public boolean show(WorkflowControl control, String toolName, McpCallResult.Image image) {
        if (!admitted.getAsBoolean()) {
            return false;
        }
        control.addFollowUp(WorkspaceImages.ofToolResult(toolName, image.mimeType(), image.data()));
        return true;
    }

    /** @return 모델에게 줄 결과 글 — 그림을 보이지 못하면 그 까닭이 붙는다 */
    String show(WorkflowControl control, String toolName, ToolGate.Called result, String text) {
        if (result.images().isEmpty()) {
            return text;
        }
        if (!admitted.getAsBoolean()) {
            return text + "\n" + ResultImages.NOT_SHOWN;
        }
        for (McpCallResult.Image image : result.images()) {
            control.addFollowUp(WorkspaceImages.ofToolResult(toolName, image.mimeType(), image.data()));
        }
        return text + "\n[" + result.images().size() + " image(s) of this result follow in the next message]";
    }
}
