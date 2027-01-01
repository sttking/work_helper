package com.daquv.quviagent.runtime.tool.canvas;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;

/**
 * 사람의 브라우저에 Canvas 를 재거나 조종하거나, 탭을 알려 주거나 바꿔 달라고 보내고 같은 턴에 답을 받는 왕복 — Canvas 도구들이 같은 길을 쓴다.
 * 화면은 {@code canvasLook} Node 의 id 로 {@code {"ok":true,"shape":{…}}} 또는 {@code {"ok":false,"reason":"…"}} 를 답한다.
 *
 * <p>함정: 화면의 답은 사람이 보낸 글이다 — 모양은 {@link CanvasLookShape}·{@link ControlCanvasShape} 가 아는 칸만 옮기고, 까닭은
 * 고정된 이름만 문장으로 바꾼다. 화면이 보낸 글을 까닭으로 옮기지 않는다.
 */
public final class CanvasScreen {

    public static final String CANVAS_EMPTY = "CANVAS_EMPTY";
    public static final String SCREEN_DID_NOT_ANSWER = "SCREEN_DID_NOT_ANSWER";
    public static final String SCREEN_COULD_NOT_LOOK = "SCREEN_COULD_NOT_LOOK";
    public static final String SCREEN_COULD_NOT_CONTROL = "SCREEN_COULD_NOT_CONTROL";

    // 화면이 보내는 답 하나의 글자 수 — 요소 150 개에 글 80 자씩이면 이 안에 든다.
    static final int MAX_ANSWER_CHARS = 900_000;
    static final int MAX_TABS = 200;
    /** 답 탭은 파일이 없다 — 도구는 이 앞머리와 제목으로 부른다. */
    static final String ANSWER = "answer: ";
    private static final int NAME_MAX_CHARS = 1_000;

    private static final Map<String, String> REASONS = Map.of(
            "not-shown", "The Canvas is not on the user's screen right now (on a phone the conversation may be covering it).",
            "other-conversation", "The user is viewing another conversation, so the Canvas on their screen is not this one.",
            "nothing-open", "No page is in front in the Canvas on the user's screen.",
            "other-tab", "Another tab of the Canvas is in front on the user's screen. LoadFromCanvas tells which tabs are open; "
                    + "show_tab brings one to the front when the user asks for it.",
            "no-such-tab", "No tab of the Canvas has that name. LoadFromCanvas tells which tabs are open; OpenInCanvas opens a file.",
            "unsaved", "That tab holds something the user made and has not saved, so it was left open. Tell the user, and close it "
                    + "with discard only when they say so.",
            "timeout", "The page did not answer in time — it may still be loading or may have been replaced.",
            "app-closed", "The app is no longer on the user's screen.",
            "could-not-look", "The page could not be drawn or measured.");

    /** 사람의 Canvas 에 선 탭 하나. {@code shown} 은 지금 앞에 보이는 탭이다. */
    record Tab(String name, boolean shown) {
    }

    /** 화면이 말한 탭들 — 선 차례대로. {@code open} 은 Canvas 가 펼쳐져 있는지다. {@code error} 가 있으면 화면에 묻지 못했다. */
    record Tabs(boolean open, List<Tab> tabs, String error) {

        List<String> names() {
            return tabs.stream().map(Tab::name).toList();
        }

        String shown() {
            return tabs.stream().filter(Tab::shown).map(Tab::name).findFirst().orElse(null);
        }

        /** 도구의 답에 싣는 모양. */
        Map<String, Object> told() {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("canvasOpen", open);
            data.put("tabs", names());
            if (shown() != null) {
                data.put("front", shown());
            }
            return data;
        }
    }

    /** 화면의 답 — {@code shape} 또는 실패 봉투({@code error}) 중 하나. */
    public record Reply(Map<String, Object> shape, String error) {
    }

    private CanvasScreen() {
    }

    /**
     * @param failureCode 화면이 까닭을 댄 실패의 코드
     * @param waitMs      화면을 기다리는 시간
     */
    public static Reply ask(WorkflowControl control, String mode, String name, List<Map<String, Object>> actions,
                     long waitMs, String failureCode) {
        // 화면의 답은 이 id 로만 기다리는 호출에 닿는다 — 맞혀 낼 수 없는 값이어야 한다.
        Entry.CanvasLook look = new Entry.CanvasLook("look-" + UUID.randomUUID(), mode, name, actions, waitMs);
        String text = control.awaitScreen(look, waitMs);
        if (control.isCancelled()) {
            return new Reply(null, ToolResponse.error(ToolResponse.INTERRUPTED, "The turn was interrupted."));
        }
        if (text == null) {
            return new Reply(null, ToolResponse.error(SCREEN_DID_NOT_ANSWER, Entry.CanvasLook.CONTROL.equals(mode)
                    || Entry.CanvasLook.APP.equals(mode)
                    || Entry.CanvasLook.TABS.equals(mode) && !actions.isEmpty()
                    ? "The user's screen did not answer within " + waitMs / 1000 + " s — the page may be closed, still "
                            + "loading, or the user may be viewing another conversation. Nothing is known to have been "
                            + "done; read the screen again before trying once more."
                    : "The user's screen did not answer within " + waitMs / 1000 + " s — the page may be closed or still "
                            + "loading. Nothing was measured; try once more, or ask the user."));
        }
        Map<String, Object> answer;
        try {
            answer = text.length() > MAX_ANSWER_CHARS ? Map.of()
                    : JsonMappers.DEFAULT.readValue(text, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            answer = Map.of();
        }
        if (Boolean.TRUE.equals(answer.get("ok")) && answer.get("shape") instanceof Map<?, ?>) {
            return new Reply(CanvasLookShape.map(answer.get("shape")), null);
        }
        String reason = answer.get("reason") instanceof String r ? REASONS.get(r) : null;
        if ("nothing-open".equals(answer.get("reason"))) {
            return new Reply(null, ToolResponse.error(CANVAS_EMPTY, REASONS.get("nothing-open")));
        }
        return new Reply(null, ToolResponse.error(failureCode, "The user's screen could not do it"
                + (reason == null ? "." : ": " + reason)));
    }

    /**
     * 사람의 Canvas 에 어느 탭이 서 있고 어느 것이 앞에 있는지 묻는다 — 탭은 사람도 고르고 닫으므로 화면만 안다.
     *
     * @param name  그 파일의 탭이 서기를 잠깐 기다렸다 답한다. 없으면 null
     */
    static Tabs tabs(WorkflowControl control, String name, long waitMs) {
        return tabs(ask(control, Entry.CanvasLook.TABS, name, List.of(), waitMs, SCREEN_COULD_NOT_LOOK));
    }

    /** Canvas 를 펴고 접거나 탭 하나를 앞에 세우고 닫은 뒤의 화면. {@code change} 는 하나뿐이다. */
    static Tabs change(WorkflowControl control, String name, Map<String, Object> change, long waitMs) {
        return tabs(ask(control, Entry.CanvasLook.TABS, name, List.of(change), waitMs, SCREEN_COULD_NOT_CONTROL));
    }

    private static Tabs tabs(Reply reply) {
        if (reply.error() != null) {
            return new Tabs(false, List.of(), reply.error());
        }
        List<Tab> tabs = new ArrayList<>();
        if (reply.shape().get("tabs") instanceof List<?> list) {
            for (Object item : list) {
                Map<String, Object> tab = CanvasLookShape.map(item);
                String name = fileName(tab.get("name"));
                if (name != null && tabs.size() < MAX_TABS) {
                    tabs.add(new Tab(name, Boolean.TRUE.equals(tab.get("shown"))));
                }
            }
        }
        return new Tabs(Boolean.TRUE.equals(reply.shape().get("open")), List.copyOf(tabs), null);
    }

    /** 화면이 말한 파일 이름 — 이름으로 읽히지 않는 글은 옮기지 않는다. */
    static String fileName(Object raw) {
        return raw instanceof String name && !name.isBlank() && name.length() <= NAME_MAX_CHARS
                && name.chars().noneMatch(Character::isISOControl) ? name : null;
    }
}
