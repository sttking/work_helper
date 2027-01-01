package com.daquv.quviagent.pccall;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.settings.PcThing;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.RequiredArgsConstructor;

/** 사람의 PC 의 마우스와 키보드를 쓴다(PCU-C6). 걸음이 옳은지는 앱이 판정한다 — 여기서는 모양만 본다. */
@RequiredArgsConstructor
public final class ControlPcTool implements ToolHandler {

    public static final String NAME = "ControlPc";
    /** 앱의 pcControl.ts 가 받는 수. */
    static final int MAX_STEPS = 20;
    private static final List<String> DO = List.of("move", "click", "double_click", "right_click", "drag", "scroll", "type", "key", "wait");

    private final PcControl pc;

    static ToolDefinition definition() {
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("do", Map.of("type", "string", "enum", DO));
        step.put("x", LookAtPcTool.number());
        step.put("y", LookAtPcTool.number());
        step.put("to_x", LookAtPcTool.number());
        step.put("to_y", LookAtPcTool.number());
        step.put("down", Map.of("type", "integer", "minimum", -50, "maximum", 50, "description", "scroll: notches of the wheel, negative is up"));
        step.put("right", Map.of("type", "integer", "minimum", -50, "maximum", 50, "description", "scroll: notches sideways, negative is left"));
        step.put("text", Map.of("type", "string", "maxLength", 5000, "description", "type: what to type; a line break presses Enter"));
        step.put("keys", Map.of("type", "string", "description", "key: one key or a combination, as enter, ctrl+s, alt+tab, win+r"));
        step.put("ms", Map.of("type", "integer", "minimum", 0, "maximum", 5000, "description", "wait: for something to load"));
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("why", LookAtPcTool.why());
        props.put("look", Map.of("type", "string", "description", "The 'look' id of the picture the points are in. Needed for every step with a point"));
        props.put("window", Map.of("type", "string", "description", "The 'window' id the steps are for: it is brought to the front first. Left "
                + "out, the window of the picture"));
        props.put("steps", Map.of("type", "array", "minItems", 1, "maxItems", MAX_STEPS,
                "description", "Done in order. move, click, double_click, right_click: x, y. drag: x, y, to_x, to_y. scroll: x, y and down or "
                        + "right. type: text. key: keys. wait: ms",
                "items", Map.of("type", "object", "required", List.of("do"), "properties", step)));
        return ToolDefinition.builder().name(NAME)
                .description("Uses the mouse and the keyboard of the PC of the person who asked, through their desktop app (Windows), and "
                        + "answers with a picture of how it looks afterwards, so no extra LookAtPc is needed between. The app asks the person first for what they have not allowed yet. Look first with "
                        + "LookAtPc; points are pixels of that picture. Put steps that do not depend on what comes up between them in one "
                        + "call. Starting a program: key win, then type its name and key enter. The person sees a bar with a stop button, and "
                        + "any touch of theirs on the mouse or keyboard stops you at once: 'stopped' says why, 'done' how many steps were "
                        + "done. After 'person', 'stop' or the like do not go on in this turn. Do what the person asked and no more: before "
                        + "something that cannot be taken back and that they did not ask for in so many words - sending, paying, deleting, "
                        + "agreeing to terms - ask them here first. Leave passwords and codes for them to type. Do not press the "
                        + "confirmations of this service, in its app or in a browser: they are the person's to decide. For files use ReadPcFiles "
                        + "and EditPcFiles where they are offered, and do not open by hand a place those refused. " + PcControl.OUTSIDE)
                .parameters(Map.of("type", "object", "required", List.of("why", "steps"), "properties", props)).build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public Duration waits() {
        return PcCalls.WHOLE_WAIT;
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        if (!(arguments.get("steps") instanceof List<?> steps) || steps.isEmpty() || steps.size() > MAX_STEPS) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "steps is a list of 1 to " + MAX_STEPS + " steps");
        }
        for (int i = 0; i < steps.size(); i++) {
            String wrong = steps.get(i) instanceof Map<?, ?> step ? wrong(step) : "is not a step";
            if (wrong != null) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "steps[" + i + "] " + wrong + ". Nothing was done");
            }
        }
        Set<PcThing> needs = new LinkedHashSet<>(List.of(PcThing.SCREEN));
        steps.forEach(step -> {
            Object does = ((Map<?, ?>) step).get("do");
            if (!"wait".equals(does)) {
                needs.add("type".equals(does) || "key".equals(does) ? PcThing.KEYBOARD : PcThing.MOUSE);
            }
        });
        ObjectNode args = JsonMappers.DEFAULT.createObjectNode();
        args.set("steps", JsonMappers.DEFAULT.valueToTree(steps));
        for (String name : List.of("look", "window")) {
            if (arguments.get(name) instanceof String said && !said.isBlank()) {
                args.put(name, said.strip());
            }
        }
        return pc.ask(control, toolCallId, NAME, PcCalls.PC_ACT, List.copyOf(needs), arguments, args);
    }

    private static String wrong(Map<?, ?> step) {
        List<String> needs = switch (String.valueOf(step.get("do"))) {
            case "move", "click", "double_click", "right_click", "scroll" -> List.of("x", "y");
            case "drag" -> List.of("x", "y", "to_x", "to_y");
            case "wait" -> List.of("ms");
            case "type" -> step.get("text") instanceof String text && !text.isEmpty() && text.length() <= 5000 ? List.<String>of() : null;
            case "key" -> step.get("keys") instanceof String keys && !keys.isBlank() ? List.<String>of() : null;
            default -> null;
        };
        if (needs == null) {
            return "needs a known 'do' with its text or keys";
        }
        if ("scroll".equals(step.get("do")) && !(step.get("down") instanceof Number) && !(step.get("right") instanceof Number)) {
            return "needs down or right";
        }
        return needs.stream().allMatch(n -> step.get(n) instanceof Number v && Double.isFinite(v.doubleValue()) && v.doubleValue() >= 0) ? null
                : "needs " + String.join(", ", needs) + ", each 0 or more";
    }
}
