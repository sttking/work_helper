package com.daquv.quviagent.session;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.push.Phones;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.store.PersonCallStore;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.store.SessionStore.SessionInfo;

import lombok.extern.slf4j.Slf4j;

/**
 * 턴의 사람에게 한두 문장을 그 사람의 기본 채팅에 세우고 부른다. 자기 사람에게만 가므로 확인 카드를 세우지 않는다. 부른 뒤 화면들의 답을 잠시
 * 기다려, 울렸는지를 에이전트에게 사실대로 답한다.
 */
@Slf4j
final class CallHumanTool implements ToolHandler {

    static final String NAME = "CallHuman";
    static final int MESSAGE_MAX = 500;

    private final SubSessions subSessions;
    private final SessionService sessions;
    private final SessionStore store;
    private final PersonCallStore calls;
    private final String sessionId;
    private final String person;
    private final Duration wait;
    private final PhoneCalls phones;

    /** @param wait 화면의 답을 기다리는 가장 긴 틈 */
    CallHumanTool(SubSessions subSessions, SessionService sessions, SessionStore store, PersonCallStore calls,
                   String sessionId, String person, Duration wait, PhoneCalls phones) {
        this.subSessions = subSessions;
        this.sessions = sessions;
        this.store = store;
        this.calls = calls;
        this.sessionId = sessionId;
        this.person = person;
        this.wait = wait;
        this.phones = phones;
    }

    static ToolDefinition definition() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("message", Map.of("type", "string", "maxLength", MESSAGE_MAX, "description",
                "One or two sentences to the person, in their language: what happened, and what they have to do if anything. "
                        + "It must be clear to someone who does not remember this conversation. Plain text"));
        properties.put("ring", Map.of("type", "boolean", "description",
                "true, the default, also rings: the person is called from another window or program. false only puts the "
                        + "words where the person sees them when they next look"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("message"));
        schema.put("properties", properties);
        return ToolDefinition.builder()
                .name(NAME)
                .description("Tells the person you work for something now, wherever they are: the message stands in their "
                        + "main conversation, with a way back to this one, and rings on their screen and their phone unless they "
                        + "are looking at it. Ring when they asked to be told of this, or when something needs them and they have "
                        + "probably turned to other things: work that cannot go on without them, or that failed. Do not ring "
                        + "for progress, for a result with nothing for them to do, for an answer to what they have just "
                        + "asked, or for a question or confirmation card, which calls them by itself. The person sees the "
                        + "message as you wrote it, so do not say the same again in your answer. It reaches nobody but this "
                        + "person and asks for no confirmation. In the person's quiet hours nothing rings. When they ask for hours "
                        + "without ringing, set quietHours of their own preferences (EditSettings, area my-preferences); "
                        + "when they ask not to be told of a kind of news, keep that in their own Memory if you have a tool "
                        + "for it, and follow it. The result says whether it rang: never tell the person that "
                        + "you called them, or that you will, when it did not or cannot ring")
                .parameters(schema)
                .build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        Object message = arguments == null ? null : arguments.get("message");
        if (!(message instanceof String text) || text.isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'message' is required");
        }
        if (text.strip().length() > MESSAGE_MAX) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "'message' is at most " + MESSAGE_MAX + " characters");
        }
        Object ring = arguments.get("ring");
        if (ring != null && !(ring instanceof Boolean)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "'ring' is true or false");
        }
        // 기본 채팅을 끈 사람과 아직 없는 사람에게는 이 대화에 세운다.
        String at = subSessions.defaultChatOf(person).filter(id -> subSessions.usable(id, person)).orElse(sessionId);
        String from = at.equals(sessionId) ? null : sessionId;
        Entry.SystemMessage said = new Entry.SystemMessage("said-" + UUID.randomUUID(), Entry.SystemMessage.AGENT_SAID,
                from == null ? null : titleHere(), text.strip(), from);
        if (Boolean.FALSE.equals(ring)) {
            store.recordSaid(at, person, said);
            return result("notAsked", "The message stands in the person's conversation. Nothing rang, as you asked.");
        }
        // 부름을 먼저 적는다 — 말이 선 신호를 받은 화면이 곧바로 부름을 읽는다.
        String callId = calls.open(person, at);
        try {
            store.recordSaid(at, person, said);
        } catch (RuntimeException e) {
            calls.withdraw(callId);
            throw e;
        }
        String status = settled(control, callId);
        List<Phones.Rung> rung = phones.ring(person, at, status);
        if (rung.stream().anyMatch(Phones.Rung::rang)) {
            return result("rang", PersonCallStore.RANG.equals(status)
                    ? "The message stands in the person's conversation, it rang on a screen of theirs, and their phone rang."
                    : "The message stands in the person's conversation. No screen of theirs rang, and their phone did.");
        }
        String noPhone = rung.isEmpty() ? "" : " Their phone did not ring: " + RingMyPhoneTool.described(rung) + ".";
        return switch (status) {
            case PersonCallStore.RANG -> result("rang", "The message stands in the person's conversation and it rang on a screen of theirs." + noPhone);
            case PersonCallStore.WATCHING -> result("watching",
                    "The person is looking at the conversation the message stands in, so nothing rang.");
            case PersonCallStore.OFF -> result("off", "The message stands in the person's conversation, but nothing rang: "
                    + "notifications are off in the browser they have open. They see it when they look. If they asked to be "
                    + "told, say so and put up the card that turns notifications on (OpenAccountCard, item notifications)." + noPhone);
            case PersonCallStore.QUIET -> quiet();
            default -> result("noScreen", "The message stands in the person's conversation, but nothing rang: no screen of "
                    + "theirs answered. They see it when they next open it." + noPhone);
        };
    }

    private String quiet() {
        Optional<ZonedDateTime> until = calls.quietNow(person).map(window -> window.to().atZone(window.zone()));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ring", "quietHours");
        until.ifPresent(end -> result.put("until", end.toOffsetDateTime().toString()));
        result.put("message", "The message stands in the person's conversation, but nothing rang: these are the hours in "
                + "which they asked for no ringing. It does not ring when those hours end either; they see it when they "
                + "look. If it must ring, call again after the hours end.");
        return ToolResponse.success(result);
    }

    private String titleHere() {
        Optional<SessionInfo> here = sessions.find(sessionId, person);
        return here.map(SessionInfo::title).filter(t -> !t.isBlank())
                .map(t -> TurnTexts.line(t, SubSessions.TITLE_MAX)).orElse(null);
    }

    private String settled(WorkflowControl control, String callId) {
        Instant until = Clock.systemUTC().instant().plus(wait);
        while (true) {
            String status = calls.statusOf(callId);
            if (PersonCallStore.RANG.equals(status) || PersonCallStore.WATCHING.equals(status)
                    || PersonCallStore.QUIET.equals(status)
                    || !Clock.systemUTC().instant().isBefore(until) || control != null && control.isCancelled()) {
                return status;
            }
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return status;
            }
        }
    }

    private static String result(String ring, String message) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ring", ring);
        result.put("message", message);
        return ToolResponse.success(result);
    }
}
