package com.daquv.quviagent.session;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.runtime.tool.canvas.CanvasScreen;

/**
 * StartVoice — 사람에게 카드 하나로 물어, 그 카드를 누른 화면에서 보이스를 켜고 회의 기록을 시작한다.
 *
 * <p>불변식: 서버는 마이크를 열 수 없다. 여는 것은 승인된 카드를 사람이 누른 그 페이지이고(quring-web {@code voice/asked.ts}), 다른
 * 길로 승인된 카드에는 답하는 페이지가 없다. 화면이 보낸 까닭은 고정된 이름만 문장으로 바꾼다.
 */
final class StartVoiceTool implements ToolHandler {

    static final String NAME = "StartVoice";
    static final long STATE_MS = 15_000;
    // 브라우저가 마이크를 처음 물으면 사람이 거기에도 답한다. 화면은 이보다 먼저 그만둔다(voice/asked.ts).
    static final long START_MS = 90_000;

    static final String VOICE_NOT_STARTED = "VOICE_NOT_STARTED";
    private static final int ABOUT_MAX = 500;
    private static final String STEP = "voice";

    private static final Map<String, String> REASONS = Map.ofEntries(
            Map.entry("not-offered", "The voice is not there on their screen: this deployment has no voice model, or their browser cannot listen."),
            Map.entry("no-dictation", "This deployment has no dictation model, so no meeting can be written down. An administrator sets one."),
            Map.entry("denied", "The browser or the computer does not give this page the microphone. They allow it in the browser's settings "
                    + "for this site, then ask again."),
            Map.entry("no-microphone", "No microphone was found on that device."),
            Map.entry("late", "Too long passed between their press and the microphone, so it was left closed. Ask whether to try again."),
            Map.entry("elsewhere", "Another window of their browser is writing a meeting down. It has to be ended there first."),
            Map.entry("stopped", "The record of an earlier meeting stopped and is not over. Beside the voice's logo they press whether to go on "
                    + "with it or to end it, and then ask again."),
            Map.entry("handing", "The meeting before is just being handed over for its minutes. They ask again in a moment."),
            Map.entry("failed", "The screen could not start it."));

    private final ToolGate gate;
    private final SubSessionMessages words;
    private final long stateMs;
    private final long startMs;

    StartVoiceTool(ToolGate gate, SubSessionMessages words, long stateMs, long startMs) {
        this.gate = gate;
        this.words = words;
        this.stateMs = stateMs;
        this.startMs = startMs;
    }

    static ToolDefinition definition() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("meeting", Map.of("type", "boolean", "description", "true to also write down the meeting that is held now, "
                + "until it is over; minutes are then drafted from it in this conversation. false or absent for the voice alone"));
        properties.put("about", Map.of("type", "string", "maxLength", ABOUT_MAX, "description", "With meeting: all they said about "
                + "the meeting and its minutes, word for word, numbers and names included: what it is about, how the minutes are to be "
                + "written or what matters in them, and where they go, such as an issue. Absent when they said nothing of it; do not ask"));
        return ToolDefinition.builder()
                .name(NAME)
                .description("Turns on the product's own voice on the person's screen, and with meeting starts to write down the meeting "
                        + "they are in. Only when the person has just asked for it, as in \"I am in a meeting, start recording\". It puts "
                        + "up one confirmation card; their press on it opens the microphone of the very page they press it on, and "
                        + "nothing else can. Call it at once, without asking in words first, and do not tell them to press anything "
                        + "after the card. When it is on already, no card comes and the answer says so. Returns voice and recording, as "
                        + "they stand now, and already when nothing had to be started. A rejection, a card whose time passed and a "
                        + "microphone that was not given come back as errors: say then that nothing is being recorded. "
                        + "SCREEN_DID_NOT_ANSWER: it is not known whether it started; ask them to look at the voice's logo")
                .parameters(Map.of("type", "object", "properties", properties))
                .build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        Map<String, Object> given = arguments == null ? Map.of() : arguments;
        boolean meeting = Boolean.TRUE.equals(given.get("meeting"));
        Object said = given.get("about");
        if (said != null && (!(said instanceof String s) || s.length() > ABOUT_MAX)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "about is text of at most " + ABOUT_MAX + " characters.");
        }
        String about = meeting && said != null ? said.toString().strip().replaceAll("\\s+", " ") : "";

        CanvasScreen.Reply now = ask(control, Map.of("action", STEP, "meeting", meeting), stateMs);
        if (control.isCancelled()) {
            return now.error();
        }
        if (now.shape() == null) {
            return ToolResponse.error(CanvasScreen.SCREEN_DID_NOT_ANSWER, "The page on which the person said this did not answer. It may be "
                    + "closed or loaded anew. No card was put up and nothing was started: tell them to ask again from the screen they are on.");
        }
        if (!(now.shape().get("voice") instanceof String)) {
            return ToolResponse.error(VOICE_NOT_STARTED, "Their page is from before an update and cannot start the voice from here. "
                    + "Nothing was started; it can once they load the page anew.");
        }
        String refused = refusal(now.shape());
        if (refused != null) {
            return refused;
        }
        if (Boolean.TRUE.equals(now.shape().get("already"))) {
            return told(now.shape(), true);
        }
        return gate.confirmThenOnScreen(control, toolCallId, NAME, ConfirmCard.lines(words.voiceCard(meeting, about)), card -> {
            CanvasScreen.Reply did = ask(control, Map.of("action", STEP, "card", card, "meeting", meeting, "about", about), startMs);
            if (did.shape() == null) {
                return control.isCancelled() ? did.error() : ToolResponse.error(CanvasScreen.SCREEN_DID_NOT_ANSWER, "They approved, but "
                        + "the page they pressed on did not say what became of it. It is not known whether anything was started: ask "
                        + "them to look at the voice's logo, and do not say that it was.");
            }
            String failed = refusal(did.shape());
            return failed != null ? failed : told(did.shape(), Boolean.TRUE.equals(did.shape().get("already")));
        });
    }

    private static CanvasScreen.Reply ask(WorkflowControl control, Map<String, Object> step, long waitMs) {
        return CanvasScreen.ask(control, Entry.CanvasLook.SCREEN, null, List.of(step), waitMs, CanvasScreen.SCREEN_COULD_NOT_CONTROL);
    }

    private static String refusal(Map<String, Object> shape) {
        Object reason = shape.get("reason");
        return reason == null ? null : ToolResponse.error(VOICE_NOT_STARTED,
                REASONS.getOrDefault(String.valueOf(reason), REASONS.get("failed")) + " Nothing is being recorded by this call.");
    }

    private static String told(Map<String, Object> shape, boolean already) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("voice", "on".equals(shape.get("voice")) ? "on" : "off");
        out.put("recording", Boolean.TRUE.equals(shape.get("recording")));
        if (already) {
            out.put("already", true);
        }
        // 값만 받은 모델은 이미 누른 카드를 누르라고 답한다.
        out.put("message", already ? "It was on already; nothing had to be started." : "They have pressed the card and it has started"
                + (Boolean.TRUE.equals(shape.get("recording")) ? ": the meeting is being written down now" : "")
                + ". Say that it has started; nothing is left for them to approve or press.");
        return ToolResponse.success(out);
    }
}
