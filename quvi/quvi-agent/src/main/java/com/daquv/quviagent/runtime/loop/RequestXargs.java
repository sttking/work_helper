package com.daquv.quviagent.runtime.loop;

import java.util.List;
import java.util.Map;

import com.daquv.quviagent.llm.dto.LlmMessage;

/**
 * LLM 호출마다 요청에 싣는 {@code vllm_xargs} — 호출 때의 대화를 보고 만든다. 던지지 않고, 싣지 않을 때는 null 이다.
 */
@FunctionalInterface
public interface RequestXargs {

    Map<String, Object> forCall(String workflowId, List<LlmMessage> conversation);
}
