package com.daquv.quvi.agent.common.tool;

import java.util.Map;

import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.util.RawValue;

import lombok.extern.slf4j.Slf4j;

/**
 * 실행된 호출과 막힌 시도가 <b>같은 모양</b>으로 기록되게 하는 단일 조립점 — 두 기록의 shape 이
 * 갈리면 Trajectory을 하나의 열로 읽을 수 없다.
 */
@Slf4j
public final class ToolCallJson {

    private ToolCallJson() {
    }

    /** 인자 직렬화가 실패해도 호출 자체는 기록한다. */
    public static String of(String toolName, Map<String, Object> arguments) {
        String args;
        try {
            args = JsonMappers.DEFAULT.writeValueAsString(arguments);
        } catch (Exception e) {
            log.warn("tool arguments 직렬화 실패 - tool: {}, err: {}", toolName, e.getMessage());
            args = "null";
        }
        // tool 이름은 모델이 쓴 그대로다(지어낸 이름 포함) — 손으로 따옴표를 두르면 " 나 \ 가 든 이름이 깨진 JSON 이 되고,
        // 이 문자열을 읽는 쪽(반복 호출 집계·tool 횟수·Trajectory)이 그 호출을 조용히 빠뜨린다.
        ObjectNode call = JsonMappers.DEFAULT.createObjectNode().put("tool", toolName);
        call.putRawValue("arguments", new RawValue(args));
        return call.toString();
    }
}
