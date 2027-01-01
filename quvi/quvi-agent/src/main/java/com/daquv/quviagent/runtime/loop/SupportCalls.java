package com.daquv.quviagent.runtime.loop;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.TokenUsage;

import lombok.extern.slf4j.Slf4j;

/** 턴의 회차가 아닌 LLM 호출(압축 요약·이어 물을 질문)을 그 턴의 Generation 으로 남긴다. 던지지 않는다 — 기록이 호출을 깨지 않는다. */
@Slf4j
public final class SupportCalls {

    private SupportCalls() {
    }

    /** @param response 답이 없으면 null */
    public static void answered(WorkflowRecorder recorder, String nodeName, LlmClient client, LlmRequest request,
                                LlmResponse response) {
        TokenUsage usage = response == null ? null : response.getUsage();
        record(recorder, nodeName, client, request, usage, response == null ? null : response.getContent(), null);
    }

    public static void failed(WorkflowRecorder recorder, String nodeName, LlmClient client, LlmRequest request,
                              Throwable failure) {
        Throwable cause = failure;
        while ((cause instanceof CompletionException || cause instanceof ExecutionException) && cause.getCause() != null) {
            cause = cause.getCause();
        }
        record(recorder, nodeName, client, request, null, null, cause.getClass().getSimpleName());
    }

    private static void record(WorkflowRecorder recorder, String nodeName, LlmClient client, LlmRequest request,
                               TokenUsage usage, String output, String failureClass) {
        try {
            String model = client.getLlmConfig() == null ? null : client.getLlmConfig().getModelName();
            recorder.supportCall(nodeName, new WorkflowRecorder.Generation(UUID.randomUUID().toString(), model,
                    usage == null ? null : usage.getInputTokens(), usage == null ? null : usage.getOutputTokens(),
                    usage == null ? null : usage.getTotalTokens(), output, failureClass, 0, GenerationInput.of(request),
                    List.of()));
        } catch (RuntimeException e) {
            log.warn("the {} call could not be recorded: {}", nodeName, e.toString());
        }
    }
}
