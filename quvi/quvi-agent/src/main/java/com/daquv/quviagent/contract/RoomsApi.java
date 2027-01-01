package com.daquv.quviagent.contract;

import java.util.List;

/**
 * Request and response bodies of the rooms people talk in — 1:1, group and notice rooms ({@code /api/rooms}). Times are
 * epoch ms. A room the caller is not in answers like one that does not exist. A room's id is also a session id: its live
 * signals come on the session list stream ({@code session.changed} with that id), after which the screen reads the room
 * again.
 */
public final class RoomsApi {

    private RoomsApi() {
    }

    /**
     * One row of the caller's rooms. {@code kind} is direct|group|notice. {@code name} is what to show: the title, or for a
     * room without one the names of the other people whose accounts can be used. {@code people} counts everyone in it whose account can be used, the caller too. {@code unread} is
     * how many words of others the caller has not read; {@code answered} is true when the agent's answer to the caller
     * waits unread, absent otherwise. {@code last} is absent while nothing was said. {@code personId} is the other person
     * of a 1:1, absent in other rooms. {@code agentsRead} false means no agent reads the room, one that works the caller's
     * screen included.
     */
    @WireRecord
    public record Room(String id, String kind, String name, Long people, Last last, Long updatedAt, Long unread,
                       Boolean answered, String personId, Boolean agentsRead) {
    }

    /**
     * The last words of a room. {@code mine} says the caller said them. {@code text} is empty when they were recalled
     * ({@code recalled}) or only files were sent ({@code files}, their number). {@code agent} marks the agent's answer.
     */
    @WireRecord
    public record Last(String authorId, String authorName, Boolean mine, String text, Long at, Boolean recalled,
                       Integer files, Boolean agent) {
    }

    /** {@code keepDays} is absent while no kind of room has a period. */
    @WireRecord
    public record RoomList(List<Room> rooms, String next, KeepDays keepDays) {
    }

    /** After how many days words disappear, by kind of room; a kind that keeps them is absent. */
    @WireRecord
    public record KeepDays(Integer direct, Integer group, Integer notice) {
    }

    /**
     * {@code also} is there only among the people one may pick: the other names the deployment finds a person by, for
     * example a GitHub login; absent when there are none. {@code stopped} is true only among the people of a room, for one
     * whose account can no longer be used (revoked, expired or deleted); absent otherwise. {@code messagesOff} is true only
     * there too, for one whose Group turned messages off: they read no room and cannot be tagged; absent otherwise.
     */
    @WireRecord
    public record Person(String id, String name, List<String> also, Boolean stopped, Boolean messagesOff) {

        public Person(String id, String name) {
            this(id, name, null, null, null);
        }
    }

    @WireRecord
    public record People(List<Person> people) {
    }

    /**
     * One room with what the caller may do in it. {@code title} is absent when none was given; {@code createdBy} opened it. {@code people} are those in
     * the room now, stopped accounts too, absent in a notice room; {@code size} counts those whose account can be used. {@code canWrite} is false for a reader
     * of a notice room; {@code canInvite} and {@code canLeave} are true in a group only; {@code agentsRead} false means no
     * agent finds or reads this room and none can be called in it. {@code keepDays} is after how many days words disappear,
     * absent when they are kept. {@code agentName} is what {@code @name} calls. {@code state} is the agent's, as in a
     * session. {@code turnAfter} is there only while a turn the caller started runs here: the session's stream read after
     * this number gives that turn from its start.
     */
    @WireRecord
    public record RoomDetail(String id, String kind, String name, String title, String createdBy, List<Person> people,
                             Long size, Boolean canWrite, Boolean canInvite, Boolean canLeave, Boolean agentsRead,
                             Boolean canChangeAgentAccess, Integer keepDays, String agentName, String state,
                             Long unread, Long turnAfter) {
    }

    /**
     * Opens a room with {@code people} (user ids, the caller left out). One person opens the 1:1 with them, the same one
     * every time; two or more make a new group, which may take a {@code title}.
     */
    @WireRecord
    public record RoomOpenRequest(List<String> people, String title) {
    }

    /**
     * One thing standing in a room. {@code type} is message|agent|event. A message carries {@code text}, {@code files},
     * {@code editedAt} once edited, and {@code recalled} with neither words nor files once taken back; the caller's own also
     * carries {@code unreadBy}, how many people have not read it yet, absent when all have. {@code workflowId} is the agent's
     * turn a message opened or an answer came from; such a message is not edited or recalled. An event carries {@code event}
     * (invited|left|agentsClosed|agentsOpened), its author as the one who did it, and {@code people} for the invited.
     * {@code onlyYou} marks an agent's answer that only the caller, who asked, sees until they share that turn.
     * {@code replyTo} is the message this one answers, as it is now.
     */
    @WireRecord
    public record Message(String id, String type, String authorId, String authorName, Boolean mine, String text, Long at,
                          Long editedAt, Boolean recalled, Integer unreadBy, List<File> files, String workflowId,
                          String event, List<Person> people, Boolean onlyYou, Quote replyTo, List<Reaction> reactions) {
    }

    /** A grouped emoji reaction on a message (MSG-I12). */
    @WireRecord
    public record Reaction(String emoji, Integer count, Boolean mine, List<Person> people) {
    }

    /** Adds or removes an emoji reaction on a message (MSG-C6). {@code add} null toggles. */
    @WireRecord
    public record ReactRequest(String emoji, Boolean add) {
    }

    @WireRecord
    public record ReactResponse(Boolean ok, List<Reaction> reactions) {
    }

    /**
     * What a reply answers. {@code text} is the original's first line, cut, its tags as {@code @name}; it is absent when
     * only files ({@code files}, their number) were sent. {@code gone} says the original was recalled or deleted, and
     * then only its {@code id} is there.
     */
    @WireRecord
    public record Quote(String id, String authorName, String text, Integer files, Boolean gone) {
    }

    @WireRecord
    public record File(String id, String name, Long size) {
    }

    /** Oldest first. {@code before} reads the page before this one; absent when there is none. */
    @WireRecord
    public record MessagePage(List<Message> messages, Integer before) {
    }

    /**
     * Says words in a room. {@code files} are ids of files the caller uploaded to this room and has not sent, at most 5;
     * words or a file are required. {@code [@name](person:id)} in the words tags a person, and {@code @alias} that is one person's
     * alone is kept as their tag. {@code replyTo} is the id of the person's message of this room it answers. Naming the agent ({@code @name}) also asks it. The same {@code clientRequestId} answers
     * the first result instead of saying it twice.
     */
    @WireRecord
    public record SayRequest(String text, List<String> files, String clientRequestId, String replyTo) {

        public SayRequest(String text, List<String> files, String clientRequestId) {
            this(text, files, clientRequestId, null);
        }
    }

    /** {@code messageId} is absent when the words went to the agent; {@code workflowId} is then the turn they opened or joined. */
    @WireRecord
    public record SayResponse(String messageId, String workflowId) {
    }

    @WireRecord
    public record EditRequest(String text) {
    }

    /** Reads up to {@code messageId}; absent reads everything there is now. The mark never moves back. */
    @WireRecord
    public record ReadRequest(String messageId) {
    }

    @WireRecord
    public record PeopleRequest(List<String> people) {
    }

    /** {@code title} null takes the group's name away. */
    @WireRecord
    public record TitleRequest(String title) {
    }

    @WireRecord
    public record AgentAccessRequest(Boolean agentsRead) {
    }

    /** {@code result} is left (a group) or removed (a 1:1, off the caller's list only until new words come). */
    @WireRecord
    public record LeaveResponse(String result) {
    }

    /** Copies a file of the caller's own session into the room, ready to send. An HTML page is copied as one file. */
    @WireRecord
    public record SessionFileRequest(String sessionId, String name) {
    }

    /** {@code messages} are the words found, newest first; {@code rooms} the rooms whose name or people match. */
    @WireRecord
    public record Found(List<Room> rooms, List<FoundMessage> messages) {
    }

    /** {@code roomPersonId} is the other person of a 1:1, absent in other rooms. */
    @WireRecord
    public record FoundMessage(String roomId, String roomName, String roomKind, String roomPersonId, Boolean agentsRead,
                               Message message) {
    }

    /**
     * A notice room as those who manage them see it, without its words. Its people follow {@code groupId}; {@code writers}
     * are the only ones who write in it.
     */
    @WireRecord
    public record NoticeRoom(String id, String title, String groupId, String groupName, List<Person> writers, Long people,
                             Boolean agentsRead) {
    }

    /** {@code groups} are the Groups a notice room may follow. */
    @WireRecord
    public record NoticeRoomList(List<NoticeRoom> rooms, List<Group> groups) {
    }

    @WireRecord
    public record Group(String id, String name) {
    }

    /** Makes or changes a notice room. {@code writers} are user ids in the Group; anyone not named only reads. */
    @WireRecord
    public record NoticeRoomInput(String title, String groupId, List<String> writers) {
    }
}
