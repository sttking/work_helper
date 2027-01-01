package com.daquv.quviagent.llm.openrouter;

import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.VllmResponseDto;
import com.daquv.quviagent.llm.vllm.VllmResponseParser;
import com.fasterxml.jackson.databind.ObjectMapper;

class OpenRouterResponseParser {

    private final VllmResponseParser delegate;

    OpenRouterResponseParser(ObjectMapper objectMapper) {
        this.delegate = new VllmResponseParser(objectMapper, "openrouter", "OpenRouter");
    }

    LlmResponse parseStructured(VllmResponseDto responseDto, String rawBody) {
        return delegate.parseStructured(responseDto, rawBody);
    }
}
