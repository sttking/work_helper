package com.daquv.quviagent.llm.dto;

import java.util.Collections;
import java.util.Map;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 스트리밍 LLM 응답의 개별 청크.
 *
 * <p>Provider 마다 SSE 이벤트 형식이 다르지만, 소비자에게는 다음 다섯 종류만 노출된다.</p>
 * <ul>
 *     <li>{@link ChunkType#TEXT} - 최종 응답 텍스트의 부분</li>
 *     <li>{@link ChunkType#REASONING} - thinking / reasoning 텍스트의 부분</li>
 *     <li>{@link ChunkType#TOOL_USE_PARTIAL} - tool 호출 arguments 의 부분 (name 과 index 는 meta 로 전달)</li>
 *     <li>{@link ChunkType#USAGE} - 토큰 사용량 정보 (content 는 null, meta 에 inputTokens/outputTokens)</li>
 *     <li>{@link ChunkType#DONE} - 스트림 종료 (content 는 null)</li>
 * </ul>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StreamChunk {

    public enum ChunkType {
        TEXT,
        REASONING,
        TOOL_USE_PARTIAL,
        USAGE,
        DONE
    }

    /** 청크 종류 */
    private ChunkType type;

    /** 실제 토큰/텍스트. TEXT/REASONING/TOOL_USE_PARTIAL 일 때만 유효 */
    private String content;

    /** 동일 종류의 청크 순서 (예: content block index, tool_use index). 없으면 0 */
    private int index;

    /** provider 고유 메타데이터 (tool name, finish reason 등). null-safe */
    @Builder.Default
    private Map<String, Object> meta = Collections.emptyMap();

    public static StreamChunk text(String content) {
        return StreamChunk.builder().type(ChunkType.TEXT).content(content).build();
    }

    public static StreamChunk reasoning(String content) {
        return StreamChunk.builder().type(ChunkType.REASONING).content(content).build();
    }

    public static StreamChunk toolUsePartial(int index, String argumentsDelta, Map<String, Object> meta) {
        return StreamChunk.builder()
                .type(ChunkType.TOOL_USE_PARTIAL)
                .index(index)
                .content(argumentsDelta)
                .meta(meta != null ? meta : Collections.emptyMap())
                .build();
    }

    public static StreamChunk usage(Map<String, Object> meta) {
        return StreamChunk.builder().type(ChunkType.USAGE).meta(meta != null ? meta : Collections.emptyMap()).build();
    }

    public static StreamChunk done() {
        return StreamChunk.builder().type(ChunkType.DONE).build();
    }
}
