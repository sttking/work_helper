package com.daquv.quviagent.runtime.tool;

import java.util.List;
import java.util.Map;

import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.runtime.loop.WorkflowControl;

/**
 * 이름만 실린 도구를 펼치는 내장 도구. 정의는 {@link ToolDeferral} 이 루프마다 만들어 목록에 세운다 — 미루는 도구가 없는 루프에는
 * 정의도 이 실행기도 없다. 도는 대화를 그대로 읽으므로 그 루프의 대화 목록(가변)을 받는다.
 */
final class LoadToolsTool implements ToolHandler {

    private final ToolDeferral deferral;
    private final List<LlmMessage> conversation;

    LoadToolsTool(ToolDeferral deferral, List<LlmMessage> conversation) {
        this.deferral = deferral;
        this.conversation = conversation;
    }

    @Override
    public boolean canHandle(String toolName) {
        return deferral.isLoadTools(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        return deferral.load(arguments, conversation);
    }
}
