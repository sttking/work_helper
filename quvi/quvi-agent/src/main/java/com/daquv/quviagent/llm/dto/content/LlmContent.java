package com.daquv.quviagent.llm.dto.content;

/**
 * Multimodal LLM 메시지의 구성 요소.
 * {@link TextPart}, {@link ImagePart} 등의 구체 타입이 있으며,
 * 각 provider RequestBuilder가 타입별로 분기하여 자신의 wire 포맷으로 변환한다.
 */
public interface LlmContent {
}
