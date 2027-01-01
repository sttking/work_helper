package com.daquv.quvi.service.workflow;

import com.daquv.quvi.dto.tool.ConversationMessage;

import java.util.List;

/**
 * {@link GenerationRequestFormatter} 가 생성한 사람용 텍스트를 다시 구조화한 결과.
 * 각 섹션(SYSTEM_PROMPT, MESSAGES, TOOLS, TOOL_CHOICE)을 분리 보관한다.
 */
public record ParsedGenerationInput(
        String systemPrompt,
        List<ConversationMessage> messages,
        String toolsRaw,
        String toolChoice) {
}
