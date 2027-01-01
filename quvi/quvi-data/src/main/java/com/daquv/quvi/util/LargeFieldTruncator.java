package com.daquv.quvi.util;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;

/**
 * WebSocket wire payload 의 대용량 field 절단 정책 — 단일 source of truth.
 *
 * <p>WS frame size 한도(1009 close) 를 회피하기 위한 field 단위 절단. 구조(envelope)는 보존하고
 * {@code maxFieldSize} 를 넘는 개별 string/직렬화값만 잘라 {@code "... [truncated, total N chars]"}
 * 마커를 붙인다. nl2sql / chat WS({@code WebSocketProgressCallback}) 와 quvibot wire
 * ({@code ProgressForwarder}) 가 같은 정책을 공유하도록 추출.
 */
@Slf4j
public final class LargeFieldTruncator {

    private LargeFieldTruncator() {}

    /** frame 한도에서 빼는 여유 — JSON envelope/escaping 오버헤드 흡수. */
    public static final int FRAME_MARGIN = 65536; // 64KB

    /** frameSize 에서 margin 을 뺀 실제 직렬화 목표 한도 (최소 4KB 보장). */
    public static int frameLimit(int frameSize) {
        return Math.max(4096, frameSize - FRAME_MARGIN);
    }

    /**
     * 직렬화된 WS 메시지(JSON)를 frame 한도 이하로 <b>총량</b> 보장한다. 개별 필드만 보던
     * {@link #truncateLargeFields} 의 사각(중간 크기 필드 다수의 합산 초과)을 메우는 발신 직전 backstop.
     *
     * <p>{@code frameLimit} 이하면 그대로 반환. 초과 시 파싱해 per-field 한도를 절반씩 줄이며
     * 반복 절단하고, 그래도 안 들어가면 {@code type} 만 남긴 최소 envelope 로 대체(client routing 보존).
     * object 가 아닌 JSON 이거나 파싱 실패 시 원본 유지(드묾).
     */
    public static String capJsonToFrame(String json, ObjectMapper objectMapper, int frameSize) {
        int limit = frameLimit(frameSize);
        if (json == null || json.length() <= limit) {
            return json;
        }
        try {
            Map<String, Object> map = objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
            // 이 분기에 들어왔다 = 이 메시지는 절단된다. client 가 마커 문자열을 sniff 하지 않고
            // boolean 하나로 분기하도록 top-level typed flag 를 단다 (per-field 절단/최소 envelope 공통).
            map.put("truncated", true);
            int perField = limit;
            for (int i = 0; i < 24; i++) {
                perField = Math.max(256, perField / 2);
                truncateLargeFields(map, objectMapper, perField);
                String out = objectMapper.writeValueAsString(map);
                if (out.length() <= limit) {
                    logTruncation(map.get("type"), json.length(), limit, out.length(), false);
                    return out;
                }
            }
            // pathological: 필드가 너무 많아 안 줄면 type 만 남긴 최소 envelope
            Map<String, Object> minimal = new LinkedHashMap<>();
            if (map.containsKey("type")) minimal.put("type", map.get("type"));
            minimal.put("truncated", true);
            minimal.put("error", "message exceeded frame limit (" + json.length() + " chars)");
            String out = objectMapper.writeValueAsString(minimal);
            logTruncation(map.get("type"), json.length(), limit, out.length(), true);
            return out;
        } catch (Exception e) {
            return json;
        }
    }

    // 절단이 일어났다는 사실은 client 의 typed flag 말고는 남지 않는다. 실제 workload 에서 이 줄이 찍히면
    // 누군가 정합성이 중요한 payload 를 wire 에 실은 것이므로, 빈도를 보고 한도가 아니라 그 발신원을 고친다.
    private static void logTruncation(Object type, int originalChars, int targetChars, int sentChars,
                                      boolean minimalEnvelope) {
        log.warn("Wire message over the serialization target was truncated at the send choke point — "
                        + "fix the sender that put this payload on the wire, not the frame limit. "
                        + "type={}, originalChars={}, targetChars={}, sentChars={}, minimalEnvelope={}",
                type, originalChars, targetChars, sentChars, minimalEnvelope);
    }

    /**
     * tool result JSON 문자열을 구조화 객체로 파싱해 반환하되, {@code maxFieldSize} 초과 시
     * 파싱 없이 절단된 marker string 으로 대체한다 (거대한 payload 의 wire frame 초과 방지).
     *
     * @return 파싱된 {@code Map}, 절단 marker {@code String}, 파싱 실패 시 원본 {@code String},
     *         입력이 null/blank 면 {@code null}
     */
    public static Object parseAndCap(String resultJson, ObjectMapper objectMapper, int maxFieldSize) {
        if (resultJson == null || resultJson.isBlank()) {
            return null;
        }
        if (resultJson.length() > maxFieldSize) {
            return truncatedMarker(resultJson, maxFieldSize);
        }
        try {
            return objectMapper.readValue(resultJson, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            return resultJson;
        }
    }

    /**
     * 메시지 map 의 대용량 field 를 in-place 절단한다. String 은 길이 기준, Map/Collection 은
     * 직렬화 길이 기준으로 {@code maxFieldSize} 초과분을 자른다.
     */
    public static void truncateLargeFields(Map<String, Object> message, ObjectMapper objectMapper, int maxFieldSize) {
        for (Map.Entry<String, Object> entry : message.entrySet()) {
            Object value = entry.getValue();
            if (value instanceof String str) {
                if (str.length() > maxFieldSize) {
                    entry.setValue(truncatedMarker(str, maxFieldSize));
                }
            } else if (value instanceof Map || value instanceof Collection) {
                try {
                    String serialized = objectMapper.writeValueAsString(value);
                    if (serialized.length() > maxFieldSize) {
                        entry.setValue(truncatedMarker(serialized, maxFieldSize));
                    }
                } catch (Exception ignored) {
                    // 직렬화 실패 field 는 truncate 건너뜀 (원본 유지)
                }
            }
        }
    }

    private static String truncatedMarker(String value, int maxFieldSize) {
        return value.substring(0, maxFieldSize) + "... [truncated, total " + value.length() + " chars]";
    }
}
