package com.daquv.quviagent.session;

import static com.daquv.quviagent.areas.AreaSupport.change;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.contract.RoomsApi;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.store.AnswerBubbles;
import com.daquv.quviagent.store.MessageReactions;
import com.daquv.quviagent.store.RoomStore;
import com.daquv.quviagent.store.RoomStore.Kind;
import com.daquv.quviagent.store.RoomStore.Room;
import com.daquv.quviagent.support.PersonTags;
import com.daquv.quviagent.words.Words;

/**
 * 메시지 화면에서 방에 하는 일을 그 사람의 이름으로 한다. 도구는 카드를 띄울 뿐이고, 사람이 눌러야 화면이 부르는 {@link RoomService} 가
 * 돈다. 에이전트가 읽지 않는 방은 여기에도 없는 방이라, 닫기는 있고 다시 열기는 없다.
 */
final class EditRoomTool implements ToolHandler {

    static final String NAME = "EditRoom";

    private static final String CREATE = "create";
    private static final String INVITE = "invite";
    private static final String RENAME = "rename";
    private static final String LEAVE = "leave";
    private static final String CLOSE = "close_to_agents";
    private static final String EDIT_MESSAGE = "edit_message";
    private static final String RECALL = "recall";
    private static final String REACT = "react";
    private static final String SHARE = "share_answer";
    private static final String NOTICE_CREATE = "notice_create";
    private static final String NOTICE_UPDATE = "notice_update";
    private static final int REACTED_MAX = 300;
    private static final List<String> OPERATIONS = List.of(CREATE, INVITE, RENAME, LEAVE, CLOSE, EDIT_MESSAGE, RECALL,
            REACT, SHARE, NOTICE_CREATE, NOTICE_UPDATE);

    private final RoomService rooms;
    private final SessionService sessions;
    private final Accounts accounts;
    private final ToolGate gate;
    private final String person;

    EditRoomTool(RoomService rooms, SessionService sessions, Accounts accounts, ToolGate gate, String person) {
        this.rooms = rooms;
        this.sessions = sessions;
        this.accounts = accounts;
        this.gate = gate;
        this.person = person;
    }

    /** 카드에 보일 것과, 눌린 뒤에 할 일. */
    private record Plan(String lead, List<ConfirmCard.Change> changes, List<Entry.Confirmation.Section> sections,
                        String warning, Supplier<Map<String, Object>> write) {

        Plan(String lead, String warning, Supplier<Map<String, Object>> write) {
            this(lead, List.of(), List.of(), warning, write);
        }

        Plan(String lead, List<ConfirmCard.Change> changes, Supplier<Map<String, Object>> write) {
            this(lead, changes, List.of(), null, write);
        }
    }

    static ToolDefinition definition() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("operation", Map.of("type", "string", "enum", OPERATIONS, "description",
                "create: a 1:1 (one person) or a group chat (several; title optional). invite: add people to a group "
                        + "chat. rename: a group chat's title (empty title removes it). leave: leave a group chat, or "
                        + "remove a 1:1 from the person's list. close_to_agents: stop agents reading a room. "
                        + "edit_message, recall: change or take back a message this person wrote. react: put an emoji reaction on a "
                        + "message somebody else wrote or on an agent's answer, or take their own off. share_answer: show "
                        + "the others an agent's answer that only this person sees. notice_create, notice_update: make "
                        + "or change a notice room (title, group, writers)"));
        properties.put("room", Map.of("type", "string", "description",
                "Every operation but create and notice_create: the room's roomId or exact name"));
        properties.put("people", Map.of("type", "array", "items", Map.of("type", "string"), "description",
                "create, invite: user ids or full names, without honorifics"));
        properties.put("title", Map.of("type", "string", "description",
                "create (group chat), rename, notice_create, notice_update"));
        properties.put("group", Map.of("type", "string", "description",
                "notice_create, notice_update: the id or exact name of the Group whose people the notice room holds"));
        properties.put("writers", Map.of("type", "array", "items", Map.of("type", "string"), "description",
                "notice_create, notice_update: user ids or full names of the people who may write in it, this person "
                        + "too if they are to; the whole list"));
        properties.put("messageId", Map.of("type", "string", "description",
                "edit_message, recall: from ReadSessions; left out, the last message this person wrote there. react: "
                        + "required, the messageId or an agent's answerId from ReadSessions"));
        properties.put("emoji", Map.of("type", "string", "enum", MessageReactions.ALLOWED, "description", "react: which one"));
        properties.put("remove", Map.of("type", "boolean", "default", false, "description",
                "react: true takes this person's own reaction off"));
        properties.put("text", Map.of("type", "string", "description", "edit_message: the new words, complete"));
        properties.put("workflowId", Map.of("type", "string", "description", "share_answer: from ReadSessions"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("operation"));
        schema.put("properties", properties);
        return ToolDefinition.builder()
                .name(NAME)
                .description("Does to this person's rooms with other people what the Messages screen does, when they "
                        + "ask. Each call shows them a card and happens only if they approve it; do not ask them again "
                        + "in words first. To write a message use SendRoomMessage. A room closed to agents is not there "
                        + "for this tool, so it cannot be opened to agents again from here: the person does that on the "
                        + "Messages screen. If they did not approve, do not call again unless they ask")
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
            Plan plan = plan(arguments);
            ConfirmCard card = new ConfirmCard(List.of(plan.lead()), plan.changes(), plan.warning(), List.of())
                    .withSections(plan.sections());
            return gate.confirmThenWrite(control, toolCallId, NAME, card, secrets -> {
                try {
                    return ToolResponse.success(plan.write().get());
                } catch (SessionService.Rejected e) {
                    return refused(e);
                }
            });
        } catch (SessionService.Rejected e) {
            return refused(e);
        }
    }

    private static String refused(SessionService.Rejected e) {
        return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, e.getMessage() + " Nothing was changed.");
    }

    private Plan plan(Map<String, Object> arguments) {
        String operation = required(arguments, "operation");
        return switch (operation) {
            case CREATE -> create(arguments);
            case INVITE -> invite(arguments);
            case RENAME -> rename(arguments);
            case LEAVE -> leave(arguments);
            case CLOSE -> close(arguments);
            case EDIT_MESSAGE -> editMessage(arguments);
            case RECALL -> recall(arguments);
            case REACT -> react(arguments);
            case SHARE -> share(arguments);
            case NOTICE_CREATE -> noticeCreate(arguments);
            case NOTICE_UPDATE -> noticeUpdate(arguments);
            default -> throw invalid("operation must be one of " + String.join(", ", OPERATIONS) + ".");
        };
    }

    private Plan create(Map<String, Object> arguments) {
        List<String> ids = people(arguments, "people");
        if (ids.isEmpty()) {
            throw invalid("people is required.");
        }
        mayOpen(ids);
        String title = string(arguments, "title");
        if (ids.size() == 1 && title != null) {
            throw invalid("A 1:1 takes no title.");
        }
        String lead = ids.size() == 1 ? Words.say("card.room.openDirect", "people", names(ids))
                : Words.say("card.room.openGroup", "people", names(ids));
        String me = accounts.usable(person).map(a -> a.name()).orElse(person);
        return new Plan(lead, title == null ? List.of() : List.of(change("title", null, title)), () -> {
            mayOpen(ids);
            return done("roomId", rooms.open(person, me, new RoomsApi.RoomOpenRequest(ids, title)).id());
        });
    }

    // 1:1 은 이미 있는 방일 수 있다 — 닫힌 방이면 목록에 되살리지도 id 를 알리지도 않는다(MSG-I19).
    private void mayOpen(List<String> ids) {
        if (ids.size() == 1) {
            rooms.personForAgent(person, ids.get(0));
        } else {
            rooms.requireAgentsReadNewRooms();
        }
    }

    private Plan invite(Map<String, Object> arguments) {
        Room room = room(arguments, Kind.GROUP);
        List<String> ids = people(arguments, "people");
        if (ids.isEmpty()) {
            throw invalid("people is required.");
        }
        return new Plan(Words.say("card.room.invite", "people", names(ids), "room", where(room)), List.of(), () -> {
            rooms.invite(again(room).id(), person, ids);
            return done("invited", ids);
        });
    }

    private Plan rename(Map<String, Object> arguments) {
        Room room = room(arguments, Kind.GROUP);
        Object given = arguments.get("title");
        if (!(given instanceof String title)) {
            throw invalid("title is required; an empty one removes the title.");
        }
        return new Plan(title.isBlank() ? Words.say("card.room.untitle", "room", where(room))
                : Words.say("card.room.rename", "room", where(room)),
                List.of(change("title", room.title(), title.isBlank() ? null : title.strip())), () -> {
                    rooms.rename(again(room).id(), person, title);
                    return done("renamed", true);
                });
    }

    private Plan leave(Map<String, Object> arguments) {
        Room room = room(arguments, null);
        if (room.kind() == Kind.NOTICE) {
            throw invalid("A notice room follows its Group; nobody leaves it.");
        }
        boolean direct = room.kind() == Kind.DIRECT;
        return new Plan(direct ? Words.say("card.room.removeDirect", "room", where(room))
                : Words.say("card.room.leave", "room", where(room)), direct ? null : Words.say("card.room.leave.warn"),
                () -> done("result", rooms.leave(again(room).id(), person).result()));
    }

    private Plan close(Map<String, Object> arguments) {
        Room room = room(arguments, null);
        return new Plan(Words.say("card.room.close", "room", where(room)), Words.say("card.room.close.warn"),
                () -> {
                    Room now = again(room);
                    if (now.kind() == Kind.NOTICE && rooms.managesNotices(person)) {
                        rooms.noticeAgentAccess(person, now.id(), false);
                    } else {
                        rooms.agentAccess(now.id(), person, false);
                    }
                    return done("closedToAgents", true);
                });
    }

    private Plan editMessage(Map<String, Object> arguments) {
        Room room = room(arguments, null);
        String text = rooms.tagged(required(arguments, "text"), person);
        RoomsApi.Message said = rooms.ownMessage(room.id(), person, string(arguments, "messageId"));
        return new Plan(Words.say("card.room.editMessage", "room", where(room)),
                List.of(change("roomMessage", PersonTags.plain(said.text()), PersonTags.plain(text))),
                () -> {
                    rooms.edit(again(room).id(), person, said.id(), text);
                    return done("messageId", said.id());
                });
    }

    private Plan recall(Map<String, Object> arguments) {
        Room room = room(arguments, null);
        RoomsApi.Message said = rooms.ownMessage(room.id(), person, string(arguments, "messageId"));
        return new Plan(Words.say("card.room.recall", "room", where(room)), List.of(),
                sections(PersonTags.plain(said.text()), said.files() == null ? List.of()
                        : said.files().stream().map(f -> f.name()).toList()), Words.say("card.room.recall.warn"), () -> {
            rooms.recall(again(room).id(), person, said.id());
            return done("recalled", said.id());
        });
    }

    private Plan react(Map<String, Object> arguments) {
        Room room = room(arguments, null);
        String messageId = required(arguments, "messageId");
        String emoji = required(arguments, "emoji");
        if (!MessageReactions.isAllowed(emoji)) {
            throw invalid("emoji must be one of " + String.join(", ", MessageReactions.ALLOWED) + ".");
        }
        boolean remove = Boolean.TRUE.equals(arguments.get("remove"));
        RoomStore.Item said = rooms.reactable(room.id(), person, messageId);
        String words = PersonTags.plain(said.agent() ? AnswerBubbles.joined(said.text()) : said.text());
        String glyph = MessageReactions.glyph(emoji);
        String lead = remove ? Words.say("card.room.unreact", "room", where(room), "glyph", glyph)
                : Words.say("card.room.react", "room", where(room), "glyph", glyph);
        return new Plan(lead, List.of(), sections(TurnTexts.clip(words, REACTED_MAX), said.files() == null ? List.of()
                : said.files().stream().map(f -> f.name()).toList()), null, () -> {
            rooms.react(again(room).id(), person, messageId, emoji, !remove);
            return done(remove ? "removed" : "reacted", emoji);
        });
    }

    private Plan share(Map<String, Object> arguments) {
        Room room = room(arguments, null);
        String workflowId = required(arguments, "workflowId");
        List<String> answer = rooms.unsharedAnswer(room.id(), person, workflowId);
        return new Plan(Words.say("card.room.share", "room", where(room)), List.of(), List.of(
                new Entry.Confirmation.Section(Words.say("card.section.answer"), null, String.join("\n", answer))),
                Words.say("card.room.share.warn"), () -> {
                    Room now = again(room);
                    if (!answer.equals(rooms.unsharedAnswer(now.id(), person, workflowId))) {
                        throw new SessionService.Rejected("message.changed", "The answer is not the one on the card "
                                + "any more.");
                    }
                    sessions.share(now.id(), person, workflowId);
                    return done("shared", workflowId);
                });
    }

    private Plan noticeCreate(Map<String, Object> arguments) {
        RoomsApi.NoticeRoomList all = rooms.notices(person);
        String title = required(arguments, "title");
        RoomsApi.Group group = group(all, required(arguments, "group"));
        List<String> writers = writers(arguments);
        return new Plan(Words.say("card.room.makeNotice", "name", title),
                List.of(change("noticeGroup", null, group.name()), change("noticeWriters", null, writerNames(writers))),
                () -> done("roomId", rooms.makeNotice(person,
                        new RoomsApi.NoticeRoomInput(title, group.id(), writers)).id()));
    }

    // 관리하는 사람은 그 방의 참가자가 아닐 수 있어 화면처럼 관리 목록에서 찾는다.
    private Plan noticeUpdate(Map<String, Object> arguments) {
        RoomsApi.NoticeRoomList all = rooms.notices(person);
        String asked = required(arguments, "room").strip();
        List<RoomsApi.NoticeRoom> found = all.rooms().stream().filter(n -> n.agentsRead()
                && (n.id().equals(asked) || n.title().equalsIgnoreCase(asked))).toList();
        if (found.size() != 1) {
            throw invalid(found.isEmpty() ? "There is no notice room '" + asked + "' an agent may read."
                    : "More than one notice room has this name. Pass the id: " + String.join(", ",
                            found.stream().map(RoomsApi.NoticeRoom::id).toList()) + ".");
        }
        RoomsApi.NoticeRoom now = found.get(0);
        String title = Objects.requireNonNullElse(string(arguments, "title"), now.title());
        RoomsApi.Group group = string(arguments, "group") != null ? group(all, string(arguments, "group"))
                : new RoomsApi.Group(now.groupId(), now.groupName());
        List<String> writers = arguments.get("writers") != null ? writers(arguments)
                : now.writers().stream().map(RoomsApi.Person::id).toList();
        List<String> wrote = now.writers().stream().map(RoomsApi.Person::id).toList();
        List<ConfirmCard.Change> changes = new ArrayList<>();
        if (!title.equals(now.title())) {
            changes.add(change("title", now.title(), title));
        }
        if (!group.id().equals(now.groupId())) {
            changes.add(change("noticeGroup", Objects.requireNonNullElse(now.groupName(), now.groupId()), group.name()));
        }
        if (!Set.copyOf(writers).equals(Set.copyOf(wrote))) {
            changes.add(change("noticeWriters", writerNames(wrote), writerNames(writers)));
        }
        if (changes.isEmpty()) {
            throw invalid("The notice room is already so.");
        }
        return new Plan(Words.say("card.room.changeNotice", "name", now.title()), changes, () -> {
            // 카드를 기다리는 동안 닫혔으면 없는 방이고, 달라졌으면 사람이 본 지금 값이 아니다.
            RoomsApi.NoticeRoom fresh = rooms.notices(person).rooms().stream()
                    .filter(n -> n.agentsRead() && n.id().equals(now.id())).findFirst()
                    .orElseThrow(() -> invalid("There is no such notice room an agent may read."));
            if (!fresh.title().equals(now.title()) || !fresh.groupId().equals(now.groupId())
                    || !Set.copyOf(fresh.writers()).equals(Set.copyOf(now.writers()))) {
                throw invalid("The notice room was changed while the card waited.");
            }
            rooms.changeNotice(person, now.id(), new RoomsApi.NoticeRoomInput(title, group.id(), writers));
            return done("roomId", now.id());
        });
    }

    private Object writerNames(List<String> ids) {
        return ids.isEmpty() ? CardValue.word("nobody") : names(ids);
    }

    private static List<Entry.Confirmation.Section> sections(String words, List<String> files) {
        List<Entry.Confirmation.Section> out = new ArrayList<>();
        if (!words.isBlank()) {
            out.add(new Entry.Confirmation.Section(Words.say("card.section.message"), null, words));
        }
        if (!files.isEmpty()) {
            out.add(new Entry.Confirmation.Section(Words.say("card.section.files"), files, null));
        }
        return out;
    }

    private static RoomsApi.Group group(RoomsApi.NoticeRoomList all, String asked) {
        return all.groups().stream().filter(g -> g.id().equals(asked) || g.name().equalsIgnoreCase(asked.strip()))
                .findFirst().orElseThrow(() -> invalid("There is no Group '" + asked + "'."));
    }

    private Room room(Map<String, Object> arguments, Kind only) {
        Room room = rooms.agentRoom(person, required(arguments, "room"));
        if (only != null && room.kind() != only) {
            throw invalid("Only a group chat takes people and a title.");
        }
        return room;
    }

    // 카드를 기다리는 동안 닫혔거나 나간 방이면 쓰지 않는다.
    private Room again(Room room) {
        return rooms.agentRoom(person, room.id());
    }

    private String where(Room room) {
        String name = RoomService.nameOf(room, person);
        return switch (room.kind()) {
            case DIRECT -> Words.say("card.room.direct", "name", name);
            case NOTICE -> Words.say("card.room.notice", "name", name);
            default -> Words.say("card.room.group", "name", name);
        };
    }

    private List<String> people(Map<String, Object> arguments, String argument) {
        return ids(arguments, argument, name -> rooms.accountForAgent(person, name));
    }

    // 관리하는 사람도 그 방에 쓸 사람일 수 있다.
    private List<String> writers(Map<String, Object> arguments) {
        return ids(arguments, "writers", rooms::anyAccountForAgent);
    }

    private static List<String> ids(Map<String, Object> arguments, String argument, UnaryOperator<String> account) {
        Object given = arguments.get(argument);
        if (given == null) {
            return List.of();
        }
        if (!(given instanceof List<?> list) || !list.stream().allMatch(o -> o instanceof String s && !s.isBlank())) {
            throw invalid(argument + " must be a list of ids or names.");
        }
        return list.stream().map(o -> account.apply((String) o)).distinct().toList();
    }

    private String names(List<String> ids) {
        Map<String, String> names = accounts.usableNames();
        return String.join(", ", ids.stream().map(id -> {
            String name = names.get(id);
            return name == null || name.isBlank() ? id : name + " (" + id + ")";
        }).toList());
    }

    private static Map<String, Object> done(String key, Object value) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put(key, value);
        return result;
    }

    private static String required(Map<String, Object> arguments, String name) {
        String value = string(arguments, name);
        if (value == null) {
            throw invalid(name + " is required.");
        }
        return value;
    }

    private static String string(Map<String, Object> arguments, String name) {
        Object given = arguments.get(name);
        return given instanceof String s && !s.isBlank() ? s : null;
    }

    private static SessionService.Rejected invalid(String message) {
        return new SessionService.Rejected("request.invalid", message);
    }
}
