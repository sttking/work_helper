package com.daquv.quviagent.runtime.streaming;

import java.util.function.Consumer;

import com.daquv.quviagent.llm.dto.StreamChunk;

/**
 * {@link StreamChunk} 중 화면에 흘릴 delta(TEXT·REASONING·TOOL_USE_PARTIAL)만 받는 쪽으로 넘기고,
 * USAGE·DONE 은 넘기지 않는다. 종류를 모르는 조각은 그대로 넘긴다. {@code close} 뒤에 온 조각은 버린다.
 *
 * <p>스레드 안전. {@code accept} 는 LLM HTTP 리더 스레드에서, {@code close} 는 호출이 끝난 스레드에서 불린다.
 */
public final class StreamingChunkBatcher implements AutoCloseable {

    private final Consumer<StreamChunk> downstream;

    private volatile boolean closed;

    public StreamingChunkBatcher(Consumer<StreamChunk> downstream) {
        this.downstream = downstream;
    }

    /**
     * LLM {@code onChunk} 콜백 시그니처에 그대로 전달 가능.
     */
    public void accept(StreamChunk chunk) {
        if (chunk == null || closed) {
            return;
        }
        StreamChunk.ChunkType type = chunk.getType();
        if (type == null) {
            // 모르는 조각은 버리지 않고 받는 쪽에 넘긴다 — 받는 쪽이 debug 알림으로 올린다.
            downstream.accept(chunk);
            return;
        }

        switch (type) {
            case TEXT:
            case REASONING:
            case TOOL_USE_PARTIAL:
                downstream.accept(chunk);
                break;
            default:
                // USAGE 는 현재 downstream 으로 전달하지 않고, DONE 은 끝을 알릴 뿐 내용이 없다
                break;
        }
    }

    @Override
    public void close() {
        closed = true;
    }
}
