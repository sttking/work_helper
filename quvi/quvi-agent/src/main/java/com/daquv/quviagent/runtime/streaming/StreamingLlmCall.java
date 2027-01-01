package com.daquv.quviagent.runtime.streaming;

import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;

import com.daquv.quviagent.llm.LlmClient;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.llm.dto.StreamChunk;

/**
 * node 의 LLM 호출 한 번 — 스트리밍 모드가 꺼져 있으면 한 번에 받고, 켜져 있으면 조각을 {@link StreamingChunkBatcher} 를 거쳐 흘린다.
 * 모드 판정과 batcher 의 열고 닫는 순서(어느 끝으로 끝나도 close)를 두 기반 node 가 한 곳에서 받는다.
 */
public final class StreamingLlmCall {

    private StreamingLlmCall() {
    }

    /** 이 클라이언트가 스트리밍 모드인가. */
    public static boolean enabled(LlmClient client) {
        return client != null && client.getLlmConfig() != null && client.getLlmConfig().isStreamingDefault();
    }

    /**
     * @param downstream 조각을 받는 쪽을 만든다 — 스트리밍일 때만 불리므로 호출마다의 상태(조각별 추출기 등)를 여기서 세운다
     */
    public static CompletableFuture<LlmResponse> invoke(LlmClient client, String nodeName, LlmRequest request,
            String nodeId, String workflowId, Supplier<Consumer<StreamChunk>> downstream) {
        if (!enabled(client)) {
            return client.callLLM(nodeName, request, nodeId, workflowId);
        }
        StreamingChunkBatcher batcher = new StreamingChunkBatcher(downstream.get());
        request.setStreaming(true);
        return client.callLLMStream(nodeName, request, batcher::accept, nodeId, workflowId)
                .whenComplete((resp, err) -> batcher.close());
    }
}
