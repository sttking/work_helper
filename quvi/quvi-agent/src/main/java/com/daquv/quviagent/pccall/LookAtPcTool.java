package com.daquv.quviagent.pccall;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.settings.PcThing;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.RequiredArgsConstructor;

/** 사람의 PC 의 화면이나 창 하나를 그림으로 본다(PCU-C6). */
@RequiredArgsConstructor
public final class LookAtPcTool implements ToolHandler {

    public static final String NAME = "LookAtPc";

    private final PcControl pc;

    static ToolDefinition definition() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("op", Map.of("type", "string", "enum", List.of("look", "withdraw"), "description", "look, the one when left out. withdraw: end "
                + "what the person allowed of the screen, the mouse and the keyboard, when they say to stop using them"));
        props.put("why", why());
        props.put("alsoNeeds", Map.of("type", "array", "items", Map.of("type", "string", "enum", List.of("mouse", "keyboard")), "description",
                "look: what the work will use of the PC after this look, so that the person is asked once for all of it. Empty or left out when "
                        + "looking is all"));
        props.put("window", Map.of("type", "string", "description", "The 'window' id of one window, from an earlier answer: only that window, "
                + "also where another covers it. Left out, a whole screen"));
        props.put("screen", Map.of("type", "integer", "minimum", 1, "description", "Which screen, where the PC has several. Left out, the one "
                + "the front window is on"));
        props.put("zoom", Map.of("type", "object", "required", List.of("look", "x", "y", "width", "height"),
                "description", "A part of an earlier picture, sharper: for small text",
                "properties", Map.of("look", Map.of("type", "string"), "x", number(), "y", number(), "width", number(), "height", number())));
        return ToolDefinition.builder().name(NAME)
                .description("Takes a picture of the screen, or of one window, of the PC of the person who asked, through their desktop app "
                        + "(Windows). Use it when they want something on their own computer looked at, explained or done; ControlPc clicks and "
                        + "types there. It is their real screen: look when the request needs it, and at the one window it needs rather than "
                        + "everything. The first time, the app asks the person in its own window and this waits for them; "
                        + "when they refuse, do not ask again unless they bring it up. Answers with the picture, its 'look' id (points of ControlPc are pixels of that picture, from its "
                        + "top left), its width and height, the pointer when it is in it, how many screens there are, and the open windows "
                        + "from front to back with their 'window' ids. A bar on their screen says that you are looking. Grey areas are windows "
                        + "this deployment does not open to you. For a page of this service itself LookAtScreen is the better tool. "
                        + PcControl.OUTSIDE)
                .parameters(Map.of("type", "object", "required", List.of("why"), "properties", props)).build();
    }

    static Map<String, Object> why() {
        return Map.of("type", "string", "maxLength", PcControl.MAX_WHY, "description", "Why the work needs it, one line the person reads in the "
                + "app's window when it asks them, in their language");
    }

    static Map<String, Object> number() {
        return Map.of("type", "number", "minimum", 0);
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
        if ("withdraw".equals(arguments.get("op"))) {
            return pc.withdraw(control, toolCallId);
        }
        List<PcThing> needs = new ArrayList<>(List.of(PcThing.SCREEN));
        if (arguments.get("alsoNeeds") instanceof List<?> also) {
            for (PcThing thing : List.of(PcThing.MOUSE, PcThing.KEYBOARD)) {
                if (also.contains(thing.getId())) {
                    needs.add(thing);
                }
            }
        }
        ObjectNode args = JsonMappers.DEFAULT.createObjectNode();
        if (arguments.get("window") instanceof String window && !window.isBlank()) {
            args.put("window", window.strip());
        }
        if (arguments.get("screen") instanceof Number screen) {
            args.put("screen", screen.intValue());
        }
        if (arguments.get("zoom") != null) {
            if (!(arguments.get("zoom") instanceof Map<?, ?> zoom) || !(zoom.get("look") instanceof String look)) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "zoom needs look, x, y, width and height");
            }
            args.put("look", look.strip());
            ObjectNode part = args.putObject("part");
            for (String name : List.of("x", "y", "width", "height")) {
                if (!(zoom.get(name) instanceof Number n) || !Double.isFinite(n.doubleValue()) || n.doubleValue() < 0) {
                    return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "zoom needs look, x, y, width and height");
                }
                part.put(name, n.doubleValue());
            }
        }
        return pc.ask(control, toolCallId, NAME, PcCalls.PC_LOOK, needs, arguments, args);
    }
}
