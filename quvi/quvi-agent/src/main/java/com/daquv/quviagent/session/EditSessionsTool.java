package com.daquv.quviagent.session;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.areas.AreaSupport;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.store.MessageReactions;
import com.daquv.quviagent.store.SubSessionStore;
import com.daquv.quviagent.words.Words;

/** 기본 채팅이 서브 세션을 열고 끝내고, 있는 대화에 말하고, 서브 세션의 질문에 답하고, 대화를 바꾸고 지우는 도구. 쓰기 확인을 결정하는 동작은 없다. */
final class EditSessionsTool implements ToolHandler {

    static final String NAME = "EditSessions";
    private static final String OPEN = "open";
    private static final String SAY = "say";
    private static final String ANSWER = "answer";
    private static final String SET = "set";
    private static final String FINISH = "finish";
    private static final String DELETE = "delete";
    private static final String ASK_AGAIN = "ask_again";
    private static final String REACT = "react";
    // 카드에 제목이 빠짐없이 서야 하므로 한 번에 지우는 수를 묶는다.
    static final int DELETE_MAX = 20;
    private static final int OPERATION_MAX = 32;
    private static final int REACTED_MAX = 300;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final SubSessions subSessions;
    private final String defaultChat;
    private final String person;
    private final Supplier<Set<String>> offered;
    private final ToolGate gate;
    private final ZoneId zone;
    private final SessionChanges changes;

    /** @param offered 이 턴이 모델에게 내놓은 도구의 이름 */
    EditSessionsTool(SubSessions subSessions, String defaultChat, String person, Supplier<Set<String>> offered,
                     ToolGate gate, ZoneId zone, SessionChanges changes) {
        this.changes = changes;
        this.gate = gate;
        this.zone = zone;
        this.subSessions = subSessions;
        this.defaultChat = defaultChat;
        this.person = person;
        this.offered = offered;
    }

    static ToolDefinition definition() {
        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> operations = new ArrayList<>(List.of(OPEN, SAY, ANSWER, SET, FINISH, DELETE, ASK_AGAIN, REACT));
        operations.addAll(SessionChanges.OPERATIONS);
        properties.put("operation", Map.of("type", "string", "enum", operations,
                "description",
                "open: start a new session on one piece of work (title, task, goal required). say: send words to an "
                        + "existing session (sessionId, text required); they join its running turn, or start the next one. "
                        + "answer: answer the question a session you gave work to is waiting on (sessionId, questionId, "
                        + "answers required). set: change the model or effort an existing session runs with (model or "
                        + "effort required; sessionId left out means this conversation, from its next turn). finish: take "
                        + "sessions you opened out of the person's list because their work is done (sessionIds required); no "
                        + "card, for nothing is lost: ReadSessions still finds them, and say, or the person speaking there, "
                        + "brings one back. delete: "
                        + "delete sessions of this person (sessionIds required); they see every title on a card and "
                        + "nothing is deleted unless they press to approve it. ask_again: take back a question in another session "
                        + "and everything after it, and ask the corrected one instead (sessionId, workflowId, text required); "
                        + "the person approves it on a card. react: put an emoji reaction of the person on a turn's answer, or on its "
                        + "question with onQuestion, or take it off with remove (workflowId, emoji required; sessionId left out "
                        + "means this conversation); the person approves it on a card. Each of the following puts a card the person "
                        + "approves, and sessionId left out means this conversation: rename (title), pin, unpin, stop (the "
                        + "answer running in another session), stop_background (work left running in the background after a turn: "
                        + "taskIds, or all of it when left out; what it has made so far stays), withdraw (text: words the person sent into a running answer "
                        + "that its agent has not taken yet, exactly; withdrawn false: it had taken them), send_now (have it take all "
                        + "such waiting words now, cutting its answer short if need be; after stop they start its next turn too), change_orchestrator (orchestrator), change_sandbox "
                        + "(profile), remove_file (file: an uploaded file)"));
        properties.put("profile", text(63, "change_sandbox: a sandbox profile's name, or 'default'"));
        properties.put("taskIds", Map.of("type", "array", "minItems", 1, "items", Map.of("type", "string"), "description",
                "stop_background: taskId of each, from ReadSessions"));
        properties.put("file", text(255, "remove_file: the uploaded file's name"));
        properties.put("sessionIds", Map.of("type", "array", "minItems", 1, "maxItems", DELETE_MAX, "items",
                Map.of("type", "string"), "description",
                "finish, delete: from ReadSessions or from a message about handed-over work. For delete put all of them in "
                        + "one call, so the person confirms once. Running and waiting sessions, sessions with other people "
                        + "and this conversation are never finished or deleted; sessions the person opened or pinned, and "
                        + "those whose result was not told here yet, are never finished"));
        properties.put("orchestrator", Map.of("type", "string", "enum", List.of("native", "claude", "codex"),
                "description", "open, change_orchestrator: what runs the session — native: the agent's own loop with a registered model; "
                        + "claude: Claude Code; codex: Codex. Only when the person asked for one. Left out: the same as "
                        + "this conversation's"));
        properties.put("model", text(255, "open, set: only when the person asked for a model. For claude or codex, the "
                + "model name that orchestrator itself uses, as the person gave it; for native, a registered model's name. "
                + "Left out: open takes this conversation's (none when orchestrator differs, so the deployment's setting "
                + "applies), set keeps the current one. set: 'default' drops the session's own choice"));
        properties.put("effort", Map.of("type", "string", "enum", List.of("none", "low", "medium", "high", "default"),
                "description", "open, set: only when the person asked for a reasoning effort. claude has no none. Left "
                        + "out as for model; set: 'default' drops the session's own choice"));
        properties.put("title", text(SubSessions.TITLE_MAX, "open, rename: the session's name in the person's list, in the person's "
                + "language"));
        properties.put("task", text(SubSessionStore.TASK_MAX, "open: the work in one line — what ReadSessions finds this "
                + "session by later"));
        properties.put("request", text(SubSessions.BRIEF_MAX, "open: the part of the person's own words that asks for this "
                + "work, copied exactly. Default: everything the person said in the message this turn answers"));
        properties.put("goal", text(SubSessions.BRIEF_MAX, "open: what must exist when the work is done"));
        properties.put("constraints", text(SubSessions.BRIEF_MAX, "open: what the person said must be kept or avoided. "
                + "Leave out when they said none"));
        properties.put("context", text(SubSessions.BRIEF_MAX, "open: facts from this conversation the work needs — the "
                + "session sees nothing of this conversation but this brief and the files"));
        properties.put("scope", text(SubSessions.BRIEF_MAX, "open: what is in and out, and the steps when the order "
                + "matters"));
        properties.put("tell", text(SubSessions.BRIEF_MAX, "open, say: when the person asked to be told of something that "
                + "happens in this work (\"let me know when …\"), those words of theirs, copied exactly. Kept with the "
                + "session: its agent calls the person when it happens, and the words come back with that work's news. say "
                + "adds them to what is kept. Leave out when the person did not ask"));
        properties.put("tellInstead", Map.of("type", "boolean", "default", false, "description",
                "say: tell takes the place of all that is kept; without tell, nothing is kept — when the person changed "
                        + "their mind or needs it no more"));
        properties.put("files", Map.of("type", "array", "maxItems", SubSessions.FILES_MAX, "items", Map.of("type", "string"),
                "description", "open, say: files of this conversation to copy into the session, named as ls shows them. "
                        + "The session cannot see this conversation's files otherwise"));
        properties.put("tools", Map.of("type", "array", "items", Map.of("type", "string"), "description",
                "open: names of your tools the session may use, when it must not use the rest. Default: all it would "
                        + "normally have"));
        properties.put("pcNetwork", Map.of("type", "boolean", "description",
                "open, say: whether that session reaches addresses that are not public through this person's own PC, which "
                        + "may sit on a network this server is not on. true when the work needs such an address (an "
                        + "internal site, database or MCP server); the PC's desktop app asks the person about each address "
                        + "before it connects. false turns it off. Left out: open leaves it off, say changes nothing. "
                        + "Remote servers over ssh do not need it"));
        properties.put("openAnother", Map.of("type", "boolean", "default", false, "description",
                "open: open it although a session with the same title or task exists — only when the person asked for a "
                        + "separate one"));
        properties.put("sessionId", Map.of("type", "string", "description",
                "say, answer, set, ask_again and the card operations: from ReadSessions, from open, or from a message about "
                        + "handed-over work"));
        properties.put("text", text(SubSessions.SAID_MAX, "say, ask_again: the words, complete on their own. withdraw: the "
                + "person's waiting words"));
        properties.put("workflowId", text(255, "ask_again: the turn whose question is taken back, from ReadSessions. "
                + "react: the turn, from ReadSessions"));
        properties.put("emoji", Map.of("type", "string", "enum", MessageReactions.ALLOWED, "description", "react: which one"));
        properties.put("remove", Map.of("type", "boolean", "default", false, "description",
                "react: true takes the person's own reaction off"));
        properties.put("onQuestion", Map.of("type", "boolean", "default", false, "description",
                "react: true for the turn's question instead of its answer"));
        properties.put("questionId", Map.of("type", "string", "description",
                "answer: from the message that brought the question, or from ReadSessions"));
        properties.put("answers", Map.of("type", "array", "minItems", 1, "maxItems", 4, "items",
                Map.of("type", "string", "maxLength", SubSessions.BRIEF_MAX), "description",
                "answer: one answer for each question, in order — an option's label exactly, or your own words"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("operation"));
        schema.put("properties", properties);
        return ToolDefinition.builder()
                .name(NAME)
                .description("Hands work to another session of this person, or talks to one: it starts right away, runs "
                        + "as this person, and stays in their list, where they can step in. No confirmation card is shown "
                        + "for open, say, answer, set and finish; every other operation shows one. A write inside that session still waits for the person's own "
                        + "confirmation, which no tool gives. finish returns finished and kept, delete returns deleted "
                        + "and kept (each kept with the reason); after delete tell the person both. Call ReadSessions before open, so work already handed over is continued with say, "
                        + "not opened twice. The call returns once the work has started; the result, or a question it "
                        + "asks, comes as a later message here, so end your turn instead of waiting. Use delegate instead "
                        + "for a lookup whose summary you need inside this turn. open returns sessionId, title and files "
                        + "(names in that session); say returns joined (true: added to the running turn). "
                        + "With pcNetwork both return pcNetwork {on, appLinked}; when it is on and appLinked is false, tell the "
                        + "person to start the desktop app and sign in, for nothing goes through the PC until then")
                .parameters(schema)
                .build();
    }

    private static Map<String, Object> text(int max, String description) {
        return Map.of("type", "string", "maxLength", max, "description", description);
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        try {
            // 켜고 끄기와 기본 채팅은 턴이 도는 동안에도 바뀐다.
            if (!subSessions.isDefaultChat(defaultChat, person)) {
                throw new SubSessions.Refused(ToolResponse.TOOL_NOT_AVAILABLE, "The person's default chat is off, or is "
                        + "another conversation now.");
            }
            String operation = required(arguments, "operation", OPERATION_MAX);
            return switch (operation) {
                case OPEN -> open(control, arguments);
                case SAY -> say(control, arguments);
                case ANSWER -> answer(control, arguments);
                case SET -> set(arguments);
                case FINISH -> finish(arguments);
                case DELETE -> delete(control, toolCallId, arguments);
                case ASK_AGAIN -> askAgain(control, toolCallId, arguments);
                case REACT -> react(control, toolCallId, arguments);
                default -> change(control, toolCallId, operation, arguments);
            };
        } catch (SubSessions.Refused e) {
            return ToolResponse.error(e.code(), e.getMessage());
        }
    }

    private String open(WorkflowControl control, Map<String, Object> arguments) {
        String title = required(arguments, "title", SubSessions.TITLE_MAX);
        String task = required(arguments, "task", SubSessionStore.TASK_MAX);
        String goal = required(arguments, "goal", SubSessions.BRIEF_MAX);
        SubSessions.Opened opened = subSessions.open(defaultChat, person, control.workflowId(), title, task,
                optional(arguments, "request", SubSessions.BRIEF_MAX), goal,
                optional(arguments, "constraints", SubSessions.BRIEF_MAX),
                optional(arguments, "context", SubSessions.BRIEF_MAX), optional(arguments, "scope", SubSessions.BRIEF_MAX),
                optional(arguments, "tell", SubSessions.BRIEF_MAX), files(arguments), tools(arguments), Boolean.TRUE.equals(arguments.get("openAnother")), pcNetwork(arguments),
                new SessionService.Named(optional(arguments, "orchestrator", 16), optional(arguments, "model", 255),
                        optional(arguments, "effort", 16)));
        return ToolResponse.success(with(opened.pcNetwork(), Map.of("sessionId", opened.sessionId(), "title", opened.title(),
                "state", "running", "files", opened.files())));
    }

    private String say(WorkflowControl control, Map<String, Object> arguments) {
        String sessionId = required(arguments, "sessionId", 255);
        SubSessions.Sent sent = subSessions.say(defaultChat, person, sessionId, required(arguments, "text",
                SubSessions.SAID_MAX), files(arguments), pcNetwork(arguments),
                optional(arguments, "tell", SubSessions.BRIEF_MAX), Boolean.TRUE.equals(arguments.get("tellInstead")));
        subSessions.seen(defaultChat, person, sessionId, control.workflowId());
        return ToolResponse.success(with(sent.pcNetwork(), Map.of("sessionId", sessionId, "joined", sent.joined(), "files",
                sent.files())));
    }

    private static List<String> sessionIds(Map<String, Object> arguments, String operation) {
        List<String> sessionIds = strings(arguments, "sessionIds").stream().distinct().toList();
        if (sessionIds.isEmpty()) {
            throw invalid("sessionIds is required for operation '" + operation + "'.");
        }
        if (sessionIds.size() > DELETE_MAX) {
            throw invalid("sessionIds holds at most " + DELETE_MAX + " sessions; " + operation
                    + " the rest in another call.");
        }
        return sessionIds;
    }

    private String finish(Map<String, Object> arguments) {
        SubSessions.Finishing done = subSessions.finish(defaultChat, person, sessionIds(arguments, FINISH));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("finished", done.finished().stream().map(f -> row(f.sessionId(), f.title(), null)).toList());
        result.put("kept", done.kept().stream().map(k -> row(k.sessionId(), k.title(), k.reason())).toList());
        return ToolResponse.success(result);
    }

    private String delete(WorkflowControl control, String toolCallId, Map<String, Object> arguments) {
        List<String> sessionIds = sessionIds(arguments, DELETE);
        SubSessions.Deletion plan = subSessions.deletable(defaultChat, person, sessionIds);
        if (plan.doomed().isEmpty()) {
            throw new SubSessions.Refused(ToolResponse.PRECONDITION_NOT_MET, "Nothing was deleted and no card was shown. "
                    + String.join(" ", plan.kept().stream().map(k -> "'" + k.sessionId() + "': " + k.reason()).toList()));
        }
        SubSessionMessages words = subSessions.messages(person);
        List<String> doomed = plan.doomed().stream().map(d -> words.deleteLine(d.title(),
                DAY.format(Instant.ofEpochMilli(d.lastActivity()).atZone(zone)), d.untold())).toList();
        ConfirmCard card = new ConfirmCard(List.of(words.deleteHeader(doomed.size())), List.of(), words.deleteWarning(),
                List.of()).withSections(List.of(
                        new Entry.Confirmation.Section(Words.say("card.section.sessions"), doomed, null)));
        return gate.confirmThenWrite(control, toolCallId, NAME, card, secrets -> {
            SubSessions.Deletion done = subSessions.delete(defaultChat, person,
                    plan.doomed().stream().map(SubSessions.Doomed::sessionId).toList());
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("deleted", done.doomed().stream().map(d -> row(d.sessionId(), d.title(), null)).toList());
            List<SubSessions.Kept> kept = new ArrayList<>(plan.kept());
            kept.addAll(done.kept());
            result.put("kept", kept.stream().map(k -> row(k.sessionId(), k.title(), k.reason())).toList());
            return ToolResponse.success(result);
        });
    }

    private String askAgain(WorkflowControl control, String toolCallId, Map<String, Object> arguments) {
        String text = required(arguments, "text", SubSessions.SAID_MAX);
        SubSessions.Again again = subSessions.again(defaultChat, person, required(arguments, "sessionId", 255),
                required(arguments, "workflowId", 255));
        SubSessionMessages words = subSessions.messages(person);
        ConfirmCard card = new ConfirmCard(List.of(words.askAgainLine(words.name(again.title()))),
                List.of(AreaSupport.change("sessionQuestion", again.question(), text)), words.askAgainWarning(), List.of());
        return gate.confirmThenWrite(control, toolCallId, NAME, card, secrets -> {
            try {
                subSessions.askAgain(defaultChat, person, again, text);
                subSessions.seen(defaultChat, person, again.sessionId(), control.workflowId());
                return ToolResponse.success(Map.of("sessionId", again.sessionId(), "askedAgain", true));
            } catch (SubSessions.Refused e) {
                return ToolResponse.error(e.code(), e.getMessage());
            }
        });
    }

    private String react(WorkflowControl control, String toolCallId, Map<String, Object> arguments) {
        String given = optional(arguments, "sessionId", 255);
        String sessionId = given == null ? defaultChat : given;
        String emoji = required(arguments, "emoji", 64);
        if (!MessageReactions.isAllowed(emoji)) {
            throw invalid("emoji must be one of " + String.join(", ", MessageReactions.ALLOWED) + ".");
        }
        boolean remove = Boolean.TRUE.equals(arguments.get("remove"));
        SubSessions.ReactionTarget target = subSessions.reactionTarget(sessionId, person,
                required(arguments, "workflowId", 255), Boolean.TRUE.equals(arguments.get("onQuestion")));
        SubSessionMessages words = subSessions.messages(person);
        ConfirmCard card = ConfirmCard.lines(List.of(words.reactLine(words.name(target.title()),
                MessageReactions.glyph(emoji), remove))).withSections(List.of(new Entry.Confirmation.Section(
                        Words.say("card.section.message"), null, TurnTexts.clip(target.text(), REACTED_MAX))));
        return gate.confirmThenWrite(control, toolCallId, NAME, card, secrets -> {
            try {
                subSessions.react(sessionId, person, target.entryId(), emoji, !remove);
                return ToolResponse.success(Map.of("sessionId", sessionId, remove ? "removed" : "reacted", emoji));
            } catch (SessionService.Rejected e) {
                return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "Not changed: " + e.getMessage() + ".");
            }
        });
    }

    private String change(WorkflowControl control, String toolCallId, String operation, Map<String, Object> arguments) {
        if (!SessionChanges.OPERATIONS.contains(operation)) {
            throw invalid("operation must be open, say, answer, set, finish, delete, ask_again, react, " + String.join(", ",
                    SessionChanges.OPERATIONS) + ".");
        }
        SessionChanges.Plan plan = changes.plan(defaultChat, person, subSessions.messages(person), operation, arguments);
        ConfirmCard card = new ConfirmCard(plan.lines(), plan.changes(), null, List.of())
                .withSections(plan.sections());
        return gate.confirmThenWrite(control, toolCallId, NAME, card, secrets -> {
            try {
                return ToolResponse.success(plan.write().get());
            } catch (SubSessions.Refused e) {
                return ToolResponse.error(e.code(), e.getMessage());
            } catch (SessionService.Rejected e) {
                return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "Not changed: " + e.getMessage() + ".");
            }
        });
    }

    private static Map<String, Object> row(String sessionId, String title, String reason) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("sessionId", sessionId);
        row.put("title", title);
        row.put("reason", reason);
        row.values().removeIf(v -> v == null);
        return row;
    }

    private String set(Map<String, Object> arguments) {
        String sessionId = optional(arguments, "sessionId", 255);
        String model = optional(arguments, "model", 255);
        String effort = optional(arguments, "effort", 16);
        if (model == null && effort == null) {
            throw invalid("model or effort is required for operation 'set'.");
        }
        sessionId = sessionId == null ? defaultChat : sessionId;
        SessionService.Named now = subSessions.set(defaultChat, person, sessionId, model, effort);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sessionId", sessionId);
        result.put("orchestrator", now.orchestrator());
        result.put("model", now.model() == null ? "default" : now.model());
        result.put("effort", now.effort() == null ? "default" : now.effort());
        return ToolResponse.success(result);
    }

    private static Boolean pcNetwork(Map<String, Object> arguments) {
        Object given = arguments.get("pcNetwork");
        if (given != null && !(given instanceof Boolean)) {
            throw invalid("pcNetwork must be true or false.");
        }
        return (Boolean) given;
    }

    private static Map<String, Object> with(SubSessions.PcNetwork network, Map<String, Object> result) {
        if (network == null) {
            return result;
        }
        Map<String, Object> more = new LinkedHashMap<>(result);
        more.put("pcNetwork", Map.of("on", network.on(), "appLinked", network.appLinked()));
        return more;
    }

    private String answer(WorkflowControl control, Map<String, Object> arguments) {
        String sessionId = required(arguments, "sessionId", 255);
        List<String> answers = strings(arguments, "answers");
        if (answers.isEmpty()) {
            throw invalid("answers is required for operation 'answer'.");
        }
        subSessions.answer(defaultChat, person, sessionId, required(arguments, "questionId", 255), answers);
        subSessions.seen(defaultChat, person, sessionId, control.workflowId());
        return ToolResponse.success(Map.of("sessionId", sessionId, "answered", true));
    }

    private List<String> files(Map<String, Object> arguments) {
        List<String> files = strings(arguments, "files");
        if (files.size() > SubSessions.FILES_MAX) {
            throw invalid("files holds at most " + SubSessions.FILES_MAX + " names.");
        }
        return files;
    }

    // 기본 채팅이 가진 것 안에서만 고른다 — 이 두 도구는 서브 세션의 것이 아니다.
    private Set<String> tools(Map<String, Object> arguments) {
        List<String> named = strings(arguments, "tools");
        if (named.isEmpty()) {
            return null;
        }
        Set<String> have = new LinkedHashSet<>(offered.get());
        have.remove(NAME);
        have.remove(ReadSessionsTool.NAME);
        List<String> unknown = named.stream().filter(t -> !have.contains(t)).toList();
        if (!unknown.isEmpty()) {
            throw invalid("tools holds names you do not have, or that a session you open cannot have: "
                    + String.join(", ", unknown) + ". Choose from: " + String.join(", ", have) + ".");
        }
        return new LinkedHashSet<>(named);
    }

    static List<String> strings(Map<String, Object> arguments, String name) {
        Object given = arguments.get(name);
        if (given == null) {
            return List.of();
        }
        if (!(given instanceof List<?> list)) {
            throw invalid(name + " must be a list of strings.");
        }
        List<String> out = new ArrayList<>();
        for (Object one : list) {
            if (!(one instanceof String s) || s.isBlank()) {
                throw invalid(name + " must be a list of strings, none empty.");
            }
            out.add(s);
        }
        return out;
    }

    static String required(Map<String, Object> arguments, String name, int max) {
        String value = optional(arguments, name, max);
        if (value == null) {
            throw new SubSessions.Refused(ToolResponse.MISSING_ARGUMENT, name + " is required"
                    + (arguments.get("operation") instanceof String o ? " for operation '" + o + "'." : "."));
        }
        return value;
    }

    static String optional(Map<String, Object> arguments, String name, int max) {
        Object given = arguments.get(name);
        if (given == null || given instanceof String s && s.isBlank()) {
            return null;
        }
        if (!(given instanceof String value)) {
            throw invalid(name + " must be a string.");
        }
        if (value.strip().length() > max) {
            throw invalid(name + " is at most " + max + " characters.");
        }
        return value.strip();
    }

    static SubSessions.Refused invalid(String message) {
        return new SubSessions.Refused(ToolResponse.INVALID_ARGUMENT, message);
    }
}
