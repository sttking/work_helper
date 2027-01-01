package com.daquv.quviagent.llm.common;

/**
 * 파싱된 SSE 이벤트. {@code event:} 라인과 {@code data:} 라인을 묶어서 전달한다.
 *
 * <p>OpenAI/vLLM 같은 이벤트 이름 없이 {@code data:} 만 오는 스트림에서는 {@code event} 가 null.
 * Claude/Gemini 등 이벤트 타입이 필요한 스트림에서는 {@code event} 가 설정된다.</p>
 */
public final class SseEvent {

    /** 이벤트 이름 (nullable) */
    private final String event;

    /** data 페이로드 (여러 data: 라인은 '\n' 로 이어 붙인다) */
    private final String data;

    public SseEvent(String event, String data) {
        this.event = event;
        this.data = data;
    }

    public String getEvent() {
        return event;
    }

    public String getData() {
        return data;
    }

    /** OpenAI-style {@code [DONE]} 센티넬 여부 */
    public boolean isDone() {
        return "[DONE]".equals(data);
    }
}
