package com.daquv.quviagent.llm.common;

import java.util.function.Consumer;

/**
 * Server-Sent Events 파서.
 *
 * <p>라인 단위로 push 되는 SSE 스트림을 완성된 {@link SseEvent} 로 묶어서 콜백에 넘긴다.
 * 빈 줄이 이벤트 boundary 이며, 주석(':' 로 시작) 은 무시한다.
 * {@code event:} 가 없으면 이벤트 이름은 null 로 전달된다.</p>
 *
 * <p>본 파서는 <b>stateful</b> 하며 단일 스트림에 대해서만 사용되어야 한다.</p>
 */
public class SseEventParser {

    private final Consumer<SseEvent> onEvent;

    private String pendingEvent;
    private StringBuilder pendingData;

    public SseEventParser(Consumer<SseEvent> onEvent) {
        this.onEvent = onEvent;
        this.pendingData = new StringBuilder();
    }

    /**
     * 라인 하나를 파서에 공급한다. 개행 문자는 제거되어 있어야 한다.
     */
    public void feedLine(String line) {
        if (line == null) {
            return;
        }
        // BOM / trailing CR 제거
        if (!line.isEmpty() && line.charAt(line.length() - 1) == '\r') {
            line = line.substring(0, line.length() - 1);
        }

        // 빈 줄: 이벤트 경계
        if (line.isEmpty()) {
            flush();
            return;
        }

        // 주석
        if (line.charAt(0) == ':') {
            return;
        }

        int colon = line.indexOf(':');
        String field;
        String value;
        if (colon < 0) {
            field = line;
            value = "";
        } else {
            field = line.substring(0, colon);
            value = line.substring(colon + 1);
            // SSE 스펙: field 뒤의 첫 space 1개 제거
            if (!value.isEmpty() && value.charAt(0) == ' ') {
                value = value.substring(1);
            }
        }

        switch (field) {
            case "event":
                pendingEvent = value;
                break;
            case "data":
                if (pendingData.length() > 0) {
                    pendingData.append('\n');
                }
                pendingData.append(value);
                break;
            case "id":
            case "retry":
                // 본 구현에서는 사용하지 않음
                break;
            default:
                // 알 수 없는 field 는 무시
                break;
        }
    }

    /**
     * 스트림이 끝났을 때 호출 — 대기 중 이벤트가 남아 있으면 flush.
     */
    public void finish() {
        flush();
    }

    private void flush() {
        if (pendingEvent == null && pendingData.length() == 0) {
            return;
        }
        String data = pendingData.toString();
        onEvent.accept(new SseEvent(pendingEvent, data));
        pendingEvent = null;
        pendingData.setLength(0);
    }
}
