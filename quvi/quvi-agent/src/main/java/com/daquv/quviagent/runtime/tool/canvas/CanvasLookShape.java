package com.daquv.quviagent.runtime.tool.canvas;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;

/**
 * 화면이 보낸 look 을 모델이 읽을 모양으로 다시 세운다 — 아는 칸만 옮기고, 수는 상한까지, 글은 길이까지 자른다.
 *
 * <p>계약: 판정은 화면이 보낸 값이 아니라 이 칸 목록이 한다 — 화면이 무엇을 더 실어 보내도(그림 포함) 여기 없는 칸은 옮기지
 * 않는다.
 */
final class CanvasLookShape {

    static final int MAX_PROBLEMS = 30;
    static final int MAX_UNSTABLE = 10;
    static final int MAX_ACTIONS = 5;
    static final int TEXT_MAX_CHARS = 80;
    static final int MAX_ELEMENTS = 150;

    private static final Set<String> PROBLEM_KINDS = Set.of(
            "overflow-x", "overlap", "clipped", "empty-chart", "low-contrast", "runtime-error");
    private static final Set<String> BUSY = Set.of("data", "fonts");
    private static final Set<String> ACTIONS = Set.of("click", "scroll", "key");
    private static final Pattern ROLE = Pattern.compile("[a-z][a-z-]{0,19}");

    private CanvasLookShape() {
    }

    /** JSON 으로 적은 글자 수. 적을 수 없으면 가장 큰 수. */
    static int jsonLength(Object value) {
        try {
            return JsonMappers.DEFAULT.writeValueAsString(value).length();
        } catch (JsonProcessingException e) {
            return Integer.MAX_VALUE;
        }
    }

    static Map<String, Object> of(Map<String, Object> raw) {
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> viewport = numbers(map(raw.get("viewport")),
                "width", "height", "scrollX", "scrollY", "scrollWidth", "scrollHeight");
        if (!viewport.isEmpty()) {
            out.put("viewport", viewport);
        }
        List<String> busy = new ArrayList<>();
        for (Object b : list(raw.get("busy"))) {
            if (b instanceof String v && BUSY.contains(v) && !busy.contains(v)) {
                busy.add(v);
            }
        }
        if (!busy.isEmpty()) {
            out.put("busy", busy);
        }
        List<Map<String, Object>> actions = new ArrayList<>();
        for (Object a : list(raw.get("actions"))) {
            Map<String, Object> m = map(a);
            if (actions.size() >= MAX_ACTIONS || !(m.get("do") instanceof String kind) || !ACTIONS.contains(kind)) {
                continue;
            }
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("do", kind);
            e.put("ok", Boolean.TRUE.equals(m.get("ok")));
            Map<String, Object> at = entry(map(m.get("at")));
            if (!at.isEmpty()) {
                e.put("at", at);
            }
            actions.add(e);
        }
        if (!actions.isEmpty()) {
            out.put("actions", actions);
        }
        List<Map<String, Object>> elements = new ArrayList<>();
        int omitted = 0;
        for (Object o : list(raw.get("elements"))) {
            Map<String, Object> e = element(map(o));
            if (e.isEmpty()) {
                continue;
            }
            if (elements.size() >= MAX_ELEMENTS) {
                omitted++;
                continue;
            }
            elements.add(e);
        }
        out.put("elements", elements);
        int sentOmitted = intOf(raw.get("omittedElements"));
        if (omitted + sentOmitted > 0) {
            out.put("omittedElements", omitted + sentOmitted);
        }
        List<Map<String, Object>> problems = new ArrayList<>();
        for (Object o : list(raw.get("problems"))) {
            Map<String, Object> p = problem(map(o));
            if (!p.isEmpty() && problems.size() < MAX_PROBLEMS) {
                problems.add(p);
            }
        }
        out.put("problems", problems);
        List<Map<String, Object>> unstable = new ArrayList<>();
        for (Object o : list(raw.get("unstable"))) {
            Map<String, Object> m = map(o);
            Map<String, Object> e = entry(m);
            if (e.isEmpty() || unstable.size() >= MAX_UNSTABLE) {
                continue;
            }
            e.put("changes", intOf(m.get("changes")));
            unstable.add(e);
        }
        if (!unstable.isEmpty()) {
            out.put("unstable", unstable);
        }
        return out;
    }

    private static Map<String, Object> element(Map<String, Object> m) {
        Map<String, Object> e = entry(m);
        if (e.isEmpty()) {
            return e;
        }
        int count = intOf(m.get("count"));
        if (count > 1) {
            e.put("count", count);
            Map<String, Object> first = entry(map(m.get("first")));
            Map<String, Object> last = entry(map(m.get("last")));
            if (!first.isEmpty()) {
                e.put("first", first);
            }
            if (!last.isEmpty()) {
                e.put("last", last);
            }
        }
        return e;
    }

    /** role·text·box — 접은 줄의 first·last 와 흔들린 요소도 이 모양이다. role 이 없으면 빈 것. */
    private static Map<String, Object> entry(Map<String, Object> m) {
        Map<String, Object> e = new LinkedHashMap<>();
        if (m.get("role") instanceof String role && ROLE.matcher(role).matches()) {
            e.put("role", role);
        }
        String text = text(m.get("text"), TEXT_MAX_CHARS);
        if (!text.isEmpty()) {
            e.put("text", text);
        }
        List<Integer> box = box(m.get("box"));
        if (box != null) {
            e.put("box", box);
        }
        return e.containsKey("role") || e.containsKey("box") ? e : new LinkedHashMap<>();
    }

    private static Map<String, Object> problem(Map<String, Object> m) {
        Map<String, Object> p = new LinkedHashMap<>();
        if (!(m.get("kind") instanceof String kind) || !PROBLEM_KINDS.contains(kind)) {
            return p;
        }
        p.put("kind", kind);
        List<Integer> box = box(m.get("box"));
        if (box != null) {
            p.put("box", box);
        }
        List<List<Integer>> boxes = new ArrayList<>();
        for (Object b : list(m.get("boxes"))) {
            List<Integer> one = box(b);
            if (one != null && boxes.size() < 2) {
                boxes.add(one);
            }
        }
        if (!boxes.isEmpty()) {
            p.put("boxes", boxes);
        }
        p.putAll(numbers(m, "by", "ratio"));
        String text = text(m.get("text"), TEXT_MAX_CHARS);
        if (!text.isEmpty()) {
            p.put("text", text);
        }
        return p;
    }

    static String text(Object v, int max) {
        if (!(v instanceof String s)) {
            return "";
        }
        String flat = s.replaceAll("\\s+", " ").strip();
        return flat.length() <= max ? flat : flat.substring(0, Math.max(0, max - 1)) + "…";
    }

    static List<Integer> box(Object v) {
        List<?> l = list(v);
        if (l.size() != 4) {
            return null;
        }
        List<Integer> out = new ArrayList<>(4);
        for (Object n : l) {
            if (!(n instanceof Number num) || !Double.isFinite(num.doubleValue())) {
                return null;
            }
            out.add((int) Math.round(num.doubleValue()));
        }
        return out;
    }

    static Map<String, Object> numbers(Map<String, Object> m, String... keys) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (String k : keys) {
            if (m.get(k) instanceof Number n && Double.isFinite(n.doubleValue())) {
                double d = n.doubleValue();
                out.put(k, d == Math.rint(d) ? (Object) (long) d : (Object) (Math.round(d * 100) / 100.0));
            }
        }
        return out;
    }

    static int intOf(Object v) {
        return v instanceof Number n && Double.isFinite(n.doubleValue()) ? (int) Math.max(0, Math.min(1_000_000, n.longValue())) : 0;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object v) {
        return v instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    static List<?> list(Object v) {
        return v instanceof List<?> l ? l : List.of();
    }
}
