package com.daquv.quviagent.llm.common;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Linking 판정 요청 하나의 답. decoding processor 는 위치마다 p(필요) 를 채점해 Threshold 이상인 위치(없으면 가장 높은 하나)를
 * {@code quvllm/1 3=0.91,17=0.55} 처럼 글로 적게 한다 — 위치 번호는 보낸 위치 목록의 순서이고 오름차순이다. 서버에 남는 것이 없어
 * gateway 뒤 서버가 몇 대든 같다.
 *
 * @param picked 고른 위치 번호 → p(필요)(소수 둘째 자리까지), 번호 순. skipped 면 빈 map
 */
public record LinkingReply(boolean skipped, Map<Integer, Double> picked) {

    // processor 의 protocol 표식 — 이것으로 시작하지 않는 글은 processor 가 없는 서버가 쓴 것이다
    private static final String MARKER = DecodingProcessorSupport.MARKER + " ";

    /**
     * @param positions 보낸 위치 수
     * @throws IllegalStateException processor 가 적은 답이 아니거나 모양이 맞지 않을 때 — 일부만 읽은 답으로 고르지 않는다
     */
    public static LinkingReply parse(JsonNode completion, int positions) {
        JsonNode choice = completion.path("choices").path(0);
        String text = choice.path("text").asText("").trim();
        if (text.equals("skipped")) {
            return new LinkingReply(true, Map.of());
        }
        // max_tokens 에 걸려 끝난 글은 고른 것의 일부다 — 읽히더라도 판정이 아니다
        if ("length".equals(choice.path("finish_reason").asText(null))) {
            throw new IllegalStateException("판정 글이 출력 상한에서 잘렸습니다");
        }
        if (!text.startsWith(MARKER)) {
            throw new IllegalStateException("decoding processor 가 적은 판정 글이 아닙니다");
        }
        Map<Integer, Double> picked = new LinkedHashMap<>();
        int last = -1;
        for (String part : text.substring(MARKER.length()).split(",", -1)) {
            int eq = part.indexOf('=');
            try {
                int at = Integer.parseInt(part.substring(0, Math.max(eq, 0)));
                double p = Double.parseDouble(part.substring(eq + 1));
                if (eq <= 0 || at <= last || at >= positions || !(p >= 0.0 && p <= 1.0)) {
                    throw new IllegalStateException("판정 글의 모양이 맞지 않습니다: " + part);
                }
                picked.put(at, p);
                last = at;
            } catch (NumberFormatException e) {
                throw new IllegalStateException("판정 글의 모양이 맞지 않습니다: " + part, e);
            }
        }
        return new LinkingReply(false, Collections.unmodifiableMap(picked));
    }
}
