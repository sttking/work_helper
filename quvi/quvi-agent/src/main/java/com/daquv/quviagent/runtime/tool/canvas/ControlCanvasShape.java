package com.daquv.quviagent.runtime.tool.canvas;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 화면이 보낸 스냅샷·입력 결과를 모델이 읽을 모양으로 다시 세운다 — 아는 칸만 옮기고, 수는 상한까지, 글은 길이까지 자른다.
 *
 * <p>계약: 판정은 화면이 보낸 값이 아니라 이 칸 목록이 한다 — 화면이 무엇을 더 실어 보내도 여기 없는 칸은 옮기지 않는다.
 */
final class ControlCanvasShape {

    private static final Set<String> BUSY = Set.of("data", "fonts");
    private static final Set<String> STATES = Set.of(
            "disabled", "checked", "selected", "expanded", "collapsed", "focused", "readonly", "required", "invalid", "current");
    private static final Pattern ROLE = Pattern.compile("[a-z][a-z-]{0,19}");
    private static final Pattern QID = Pattern.compile("[A-Za-z0-9_-]{1,24}");
    /** 입력이 거절된 까닭 — 글이 아니라 고정된 이름이라 운영자에게도 준다. */
    private static final Set<String> REASONS = Set.of(
            "unknown-qid", "not-visible", "disabled", "not-a-field", "not-a-select", "no-such-option", "no-scroll-area",
            "would-navigate", "failed", "not-done", "unknown-tool", "bad-arguments", "tool-failed", "timeout");
    private static final int MAX_ACTIONS = ControlCanvasTool.MOST_STEPS;
    private static final int MAX_TOOLS = 50;
    private static final int TOOL_TEXT_MAX = 500;
    private static final int TOOL_SCHEMA_MAX = 4_000;
    /** 페이지가 제 동작의 결과나 제 상태로 한 말의 글자 수. */
    private static final int PAGE_TEXT_MAX = 8_000;

    private ControlCanvasShape() {
    }

    static Map<String, Object> of(Map<String, Object> raw) {
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> viewport = CanvasLookShape.numbers(CanvasLookShape.map(raw.get("viewport")),
                "width", "height", "scrollX", "scrollY", "scrollWidth", "scrollHeight");
        if (!viewport.isEmpty()) {
            out.put("viewport", viewport);
        }
        List<String> busy = new ArrayList<>();
        for (Object b : CanvasLookShape.list(raw.get("busy"))) {
            if (b instanceof String v && BUSY.contains(v) && !busy.contains(v)) {
                busy.add(v);
            }
        }
        if (!busy.isEmpty()) {
            out.put("busy", busy);
        }
        List<Map<String, Object>> actions = new ArrayList<>();
        for (Object a : CanvasLookShape.list(raw.get("actions"))) {
            Map<String, Object> m = CanvasLookShape.map(a);
            if (actions.size() >= MAX_ACTIONS || !(m.get("action") instanceof String kind) || !ControlCanvasTool.ACTIONS.contains(kind)) {
                continue;
            }
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("action", kind);
            boolean ok = Boolean.TRUE.equals(m.get("ok"));
            e.put("ok", ok);
            if (m.get("qid") instanceof String qid && QID.matcher(qid).matches()) {
                e.put("qid", qid);
            }
            if (!ok && m.get("reason") instanceof String reason && REASONS.contains(reason)) {
                e.put("reason", reason);
            }
            if (m.get("tool") instanceof String tool && ControlCanvasTool.TOOL.matcher(tool).matches()) {
                e.put("tool", tool);
                String result = CanvasLookShape.text(m.get("result"), PAGE_TEXT_MAX);
                if (!result.isEmpty()) {
                    e.put("result", result);
                }
            }
            actions.add(e);
        }
        if (!actions.isEmpty()) {
            out.put("actions", actions);
        }
        if (Boolean.TRUE.equals(raw.get("stale"))) {
            out.put("stale", "A step named a qid that was not in the latest snapshot, so it and the steps after it were not done. "
                    + "This snapshot is the current one.");
        }
        List<Map<String, Object>> tools = tools(raw.get("tools"));
        if (!tools.isEmpty()) {
            out.put("tools", tools);
        }
        String context = CanvasLookShape.text(raw.get("context"), PAGE_TEXT_MAX);
        if (!context.isEmpty()) {
            out.put("context", context);
        }
        List<Map<String, Object>> elements = new ArrayList<>();
        int omitted = 0;
        for (Object o : CanvasLookShape.list(raw.get("elements"))) {
            Map<String, Object> e = element(CanvasLookShape.map(o));
            if (e.isEmpty()) {
                continue;
            }
            if (elements.size() >= CanvasLookShape.MAX_ELEMENTS) {
                omitted++;
                continue;
            }
            elements.add(e);
        }
        out.put("elements", elements);
        int sentOmitted = CanvasLookShape.intOf(raw.get("omittedElements"));
        if (omitted + sentOmitted > 0) {
            out.put("omittedElements", omitted + sentOmitted);
        }
        return out;
    }

    private static List<Map<String, Object>> tools(Object raw) {
        List<Map<String, Object>> tools = new ArrayList<>();
        for (Object o : CanvasLookShape.list(raw)) {
            Map<String, Object> m = CanvasLookShape.map(o);
            if (tools.size() >= MAX_TOOLS || !(m.get("name") instanceof String name)
                    || !ControlCanvasTool.TOOL.matcher(name).matches()) {
                continue;
            }
            Map<String, Object> tool = new LinkedHashMap<>();
            tool.put("name", name);
            String description = CanvasLookShape.text(m.get("description"), TOOL_TEXT_MAX);
            if (!description.isEmpty()) {
                tool.put("description", description);
            }
            Map<String, Object> schema = CanvasLookShape.map(m.get("inputSchema"));
            if (!schema.isEmpty() && CanvasLookShape.jsonLength(schema) <= TOOL_SCHEMA_MAX) {
                tool.put("inputSchema", schema);
            }
            tools.add(tool);
        }
        return tools;
    }

    private static Map<String, Object> element(Map<String, Object> m) {
        Map<String, Object> e = entry(m);
        if (e.isEmpty()) {
            return e;
        }
        int count = CanvasLookShape.intOf(m.get("count"));
        if (count > 1) {
            e.put("count", count);
            Map<String, Object> first = entry(CanvasLookShape.map(m.get("first")));
            Map<String, Object> last = entry(CanvasLookShape.map(m.get("last")));
            if (!first.isEmpty()) {
                e.put("first", first);
            }
            if (!last.isEmpty()) {
                e.put("last", last);
            }
        }
        return e;
    }

    /** qid·role·name·value·state·box — 접은 줄의 first·last 도 이 모양이다. 쓸 칸이 하나도 없으면 빈 것. */
    private static Map<String, Object> entry(Map<String, Object> m) {
        Map<String, Object> e = new LinkedHashMap<>();
        if (m.get("qid") instanceof String qid && QID.matcher(qid).matches()) {
            e.put("qid", qid);
        }
        if (m.get("role") instanceof String role && ROLE.matcher(role).matches()) {
            e.put("role", role);
        }
        String name = CanvasLookShape.text(m.get("name"), CanvasLookShape.TEXT_MAX_CHARS);
        if (!name.isEmpty()) {
            e.put("name", name);
        }
        String value = CanvasLookShape.text(m.get("value"), CanvasLookShape.TEXT_MAX_CHARS);
        if (!value.isEmpty()) {
            e.put("value", value);
        }
        List<String> state = new ArrayList<>();
        for (Object o : CanvasLookShape.list(m.get("state"))) {
            if (o instanceof String st && STATES.contains(st) && !state.contains(st)) {
                state.add(st);
            }
        }
        if (!state.isEmpty()) {
            e.put("state", state);
        }
        List<Integer> box = CanvasLookShape.box(m.get("box"));
        if (box != null) {
            e.put("box", box);
        }
        return e.containsKey("qid") || e.containsKey("role") || e.containsKey("box") ? e : new LinkedHashMap<>();
    }
}
