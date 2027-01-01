package com.daquv.quviagent.session;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.contract.RoomsApi;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.store.RoomStore.Kind;
import com.daquv.quviagent.words.Words;
import lombok.extern.slf4j.Slf4j;

/**
 * 그 사람의 이름으로 방에 메시지 하나를 보낸다. 도구는 카드를 띄울 뿐이고, 사람이 [보내기]를 눌러야 나간다 — 확인 없이 보내는 길은
 * 없다.
 */
@Slf4j
final class SendRoomMessageTool implements ToolHandler {

    static final String NAME = "SendRoomMessage";

    private final RoomService rooms;
    private final SessionService sessions;
    private final Accounts accounts;
    private final ToolGate gate;
    private final String sessionId;
    private final String person;

    SendRoomMessageTool(RoomService rooms, SessionService sessions, Accounts accounts, ToolGate gate, String sessionId,
                        String person) {
        this.rooms = rooms;
        this.sessions = sessions;
        this.accounts = accounts;
        this.gate = gate;
        this.sessionId = sessionId;
        this.person = person;
    }

    static ToolDefinition definition() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("to", Map.of("type", "string", "description",
                "The one person to write to, in their 1:1: their user id or their full name, without honorifics. Give "
                        + "either to or room"));
        properties.put("room", Map.of("type", "string", "description",
                "A group chat or notice room the person is in: its roomId or its exact name"));
        properties.put("text", Map.of("type", "string", "description",
                "The message as it will be sent, complete on its own, in the person's voice and language. Plain text; "
                        + "[@name](person:id) in it tags that person"));
        properties.put("files", Map.of("type", "array", "items",
                Map.of("type", "string"), "description",
                "Files of this conversation to send with it, named as ls shows them"));
        properties.put("replyTo", Map.of("type", "string", "description",
                "To answer one message of that room: its messageId, as ReadSessions gives it with roomId. Only a "
                        + "person's message that was not recalled can be answered"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("text"));
        schema.put("properties", properties);
        return ToolDefinition.builder()
                .name(NAME)
                .description("Writes a message to other people as this person, when they ask you to send or tell "
                        + "someone something. It shows the person a card with the recipient, the text and the files; "
                        + "they may rewrite the text, and it is sent only if they press send. Do not ask for "
                        + "permission in words first — the card is the question. One call is one message to one place; "
                        + "it does not start a new group. The result says whether it was sent, and the text when the "
                        + "person rewrote it. If they did not send it, do not call again unless they ask. When you need "
                        + "their answer to go on, call WaitFor with room set to the roomId of the result, in the same "
                        + "turn: the answer then comes to this conversation by itself, and the person need not tell you")
                .parameters(schema)
                .build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        try {
            String to = string(arguments, "to");
            String room = string(arguments, "room");
            if ((to == null) == (room == null)) {
                throw new SessionService.Rejected("request.invalid", "Give exactly one of to and room.");
            }
            String words = string(arguments, "text");
            if (words == null) {
                throw new SessionService.Rejected("request.invalid", "text is required.");
            }
            String text = rooms.tagged(words, person);
            List<String> names = fileNames(arguments);
            RoomService.Target target = to != null ? rooms.personForAgent(person, to)
                    : rooms.roomForAgent(person, room);
            String replyTo = string(arguments, "replyTo");
            RoomsApi.Quote original = replyTo == null ? null : rooms.originalForAgent(target, person, replyTo);
            List<Entry.Confirmation.Attachment> attached = new ArrayList<>();
            for (String name : names) {
                attached.add(new Entry.Confirmation.Attachment(name, size(name)));
            }
            Entry.Confirmation.Message message = new Entry.Confirmation.Message(target.name(), target.kind().wire(),
                    target.personId(), text, attached, null, original == null ? null
                    : new Entry.Confirmation.Original(original.authorName(), original.text(), original.files()));
            String personName = accounts.usable(person).map(a -> a.name()).orElse(person);
            return gate.confirmThenSend(control, toolCallId, NAME,
                    ConfirmCard.message(List.of(target.kind() == Kind.DIRECT
                            ? Words.say("card.room.send.person", "name", target.name())
                            : Words.say("card.room.send.room", "name", target.name())), message),
                    approved -> send(target, personName, approved, !approved.equals(text), names, replyTo));
        } catch (SessionService.Rejected e) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, e.getMessage() + " Nothing was sent.");
        }
    }

    private ToolGate.Sent send(RoomService.Target target, String personName, String text, boolean rewritten,
                               List<String> files, String replyTo) {
        try {
            String roomId = rooms.sendForAgent(target, person, personName, sessionId, text, files, replyTo);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("sent", true);
            result.put("roomId", roomId);
            result.put("to", target.name());
            if (rewritten) {
                result.put("rewrittenByPerson", text);
            }
            result.put("answer", "If an answer is needed, call WaitFor now with room: " + roomId);
            return new ToolGate.Sent(ToolResponse.success(result), true);
        } catch (SessionService.Rejected e) {
            return new ToolGate.Sent(ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    e.getMessage() + ". Nothing was sent."), false);
        } catch (IOException | RuntimeException e) {
            log.warn("[session] a confirmed message could not be sent session={}: {}", sessionId, e.toString());
            return new ToolGate.Sent(ToolResponse.error(ToolResponse.INTERNAL_ERROR,
                    "The message could not be sent. Nothing was sent."), false);
        }
    }

    private long size(String name) {
        Path file = sessions.file(sessionId, person, name).orElseThrow(() -> new SessionService.Rejected(
                "file.notFound", "There is no file " + name + " in this conversation."));
        try {
            return Files.size(file);
        } catch (IOException e) {
            throw new SessionService.Rejected("file.failed", "The file " + name + " could not be read.");
        }
    }

    private List<String> fileNames(Map<String, Object> arguments) {
        Object given = arguments.get("files");
        if (given == null) {
            return List.of();
        }
        if (!(given instanceof List<?> list)
                || !list.stream().allMatch(o -> o instanceof String s && !s.isBlank())) {
            throw new SessionService.Rejected("request.invalid", "files must be a list of file names.");
        }
        List<String> names = list.stream().map(String::valueOf).distinct().toList();
        rooms.requireFileCount(names.size());
        return names;
    }

    private static String string(Map<String, Object> arguments, String name) {
        Object given = arguments.get(name);
        return given instanceof String s && !s.isBlank() ? s : null;
    }
}
