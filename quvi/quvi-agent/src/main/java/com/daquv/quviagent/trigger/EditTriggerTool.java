package com.daquv.quviagent.trigger;

import static com.daquv.quviagent.areas.AreaSupport.change;
import static com.daquv.quviagent.areas.AreaSupport.changed;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.CardSecrets;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.relay.IssuedWords;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.Words;

/**
 * 이 턴을 연 사람 자신의 Conversation Trigger 를 만들고 고치고 지우고 켜고 끄고 호출 key 를 바꾼다 — 어느 것이든 그 사람이 확인 카드를
 * 승인해야 쓴다. 값은 묻기 전에 재서, 받지 않을 요청으로 카드를 세우지 않는다.
 */
final class EditTriggerTool implements ToolHandler {

    static final String NAME = "EditTrigger";
    private static final List<String> OPS = List.of("create", "update", "delete", "enable", "disable", "rotateKey");
    private static final String CALL_KEY = IssuedWords.CALL_KEY;
    private static final int SKILLS_SHOWN = 30;
    private static final DateTimeFormatter CARD_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final String SEOUL = " (Asia/Seoul)";

    private final TriggerService service;
    private final String person;
    private final Long universeId;
    private final ToolGate gate;
    private final ZoneId zone;
    private final Set<String> skills;
    private final BooleanSupplier conversationBlocked;

    /**
     * @param universeId 대화가 선 Universe — 새 트리거가 그 Universe 에 선다. null 이면 어느 Universe 에도 서지 않았다
     * @param skills     이 턴이 불러올 수 있는 Skill 의 이름 — 트리거의 skill 은 이 가운데 하나다
     */
    EditTriggerTool(TriggerService service, String person, Long universeId, ToolGate gate, ZoneId zone,
                    Set<String> skills, BooleanSupplier conversationBlocked) {
        this.conversationBlocked = conversationBlocked;
        this.service = service;
        this.person = person;
        this.universeId = universeId;
        this.gate = gate;
        this.zone = zone;
        this.skills = skills;
    }

    static ToolDefinition definition() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("op", Map.of("type", "string", "enum", OPS, "description", "create: a new trigger (name, "
                + "source, and skill or message required); update: change the given fields of one; delete; enable: switch on — only "
                + "events from now on fire, never ones that happened while it was off; disable: switch off; rotateKey: "
                + "a new call key for a CALL trigger — the old key stops working at once"));
        properties.put("triggerId", Map.of("type", "string", "description", "The trigger, from ListTriggers. "
                + "Required for every op but create"));
        properties.put("name", Map.of("type", "string", "maxLength", TriggerService.MAX_NAME, "description",
                "The trigger's name; each conversation it opens is titled with it unless titlePath gives a title"));
        properties.put("source", Map.of("type", "string", "enum", List.of("TURN_ENDED", "SCHEDULE", "ONCE",
                        "CALL", "MCP"),
                "description", "create only; it cannot change later. TURN_ENDED: fires once for each person's turn "
                        + "that ends from now on (scope decides whose); SCHEDULE: fires at the cron's times; ONCE: "
                        + "fires one time at fireAt or after afterMinutes, then switches itself off — for 'tell me again "
                        + "in 15 minutes' or 'check this at 3 pm'; CALL: "
                        + "fires when an outside system calls it; MCP: fires for each new item a registered MCP Server "
                        + "reports, read with this person's own connection to it — by subscribing to resource when the "
                        + "server offers resource subscription, otherwise by calling tool every pollMinutes"));
        properties.put("scope", Map.of("type", "string", "enum", List.of("mine", "universe"), "description",
                "TURN_ENDED only, default mine. mine: the person's own turns; universe: every person's turns in "
                        + "this conversation's Universe — a turn fires only if the person may read it at that moment "
                        + "(their own, or they are a System Admin or a Universe Admin of that Universe)"));
        properties.put("cron", Map.of("type", "string", "maxLength", 100, "description", "SCHEDULE only: a "
                + "6-field Spring cron (second minute hour day-of-month month day-of-week) read in Asia/Seoul, e.g. "
                + "'0 0 9 * * MON-FRI'; fires must be at least 15 minutes apart. Saving or switching on does not "
                + "fire; a time missed while the server was down fires once; times passed while it was off never "
                + "fire"));
        properties.put("fireAt", Map.of("type", "string", "maxLength", 40, "description", "ONCE only: the date and time "
                + "it fires, e.g. 2030-01-31T15:00, read in Asia/Seoul unless it carries an offset; it must be ahead "
                + "of now. Give this or afterMinutes"));
        properties.put("afterMinutes", Map.of("type", "integer", "minimum", 1, "maximum",
                TriggerService.MAX_AFTER_MINUTES, "description", "ONCE only: minutes from the person's approval of the "
                        + "card until it fires. Use this when the person says how long to wait — the server counts it, so "
                        + "you need not know the time; the result has the time as nextFireAt"));
        properties.put("server", Map.of("type", "string", "maxLength", 64, "description", "MCP only, required: the "
                + "registered name of the MCP Server to read"));
        properties.put("resource", Map.of("type", "string", "maxLength", 1000, "description", "MCP only: the URI of "
                + "the resource to subscribe to; it is read each time the server says it changed. Give resource, tool, or "
                + "both — tool is then used only while the server offers no subscription. An empty string on update "
                + "removes it"));
        properties.put("tool", Map.of("type", "string", "maxLength", 200, "description", "MCP only: the server's own "
                + "name of a read tool to call every pollMinutes. It runs with nobody to ask, so a tool that says it "
                + "changes things is refused. An empty string on update removes it"));
        properties.put("toolArguments", Map.of("type", "object", "description", "MCP only: the arguments of every call "
                + "of tool, at most 2,000 characters of JSON. Ask for the newest items, or give cursorArgument, so that "
                + "new items are always in the result"));
        properties.put("pollMinutes", Map.of("type", "integer", "minimum", 1, "maximum",
                TriggerService.MAX_POLL_MINUTES, "description", "MCP only, required with tool: minutes between calls — "
                        + "choose it by how often that server has something new"));
        properties.put("itemsPath", Map.of("type", "string", "maxLength", TriggerService.MAX_PATH, "description",
                "MCP only, required: JSON Pointer, in what a read returns, to the array whose elements are the items (or "
                        + "to one object that is the item), e.g. /items; an empty string is the whole result"));
        properties.put("cursorPath", Map.of("type", "string", "maxLength", TriggerService.MAX_PATH, "description",
                "MCP only, required: JSON Pointer in an item to a value that only grows — a number, an ISO date-time or "
                        + "an increasing id, e.g. /updatedAt. Only items past the last one handled fire; those there "
                        + "when the trigger is saved or switched on never do"));
        properties.put("cursorArgument", Map.of("type", "string", "maxLength", TriggerService.MAX_PATH, "description",
                "MCP only: the argument of tool that takes the last handled cursor value, so a call returns only what "
                        + "came after it. An empty string on update removes it"));
        properties.put("eventKeyPath", Map.of("type", "string", "maxLength", TriggerService.MAX_PATH, "description",
                "Any source: JSON Pointer in the event's item to what names the event; the same value fires only once. "
                        + "Omit to use the source's own (an MCP item's whole content). An empty string on update removes "
                        + "it. The item is the call's body for CALL, {workflowId, sessionId, person, endedAt} for "
                        + "TURN_ENDED, {time} for SCHEDULE"));
        properties.put("targetKeyPath", Map.of("type", "string", "maxLength", TriggerService.MAX_PATH, "description",
                "Any source: JSON Pointer in the event's item to what the event is about, e.g. /issue/number. Events "
                        + "with the same value run in one conversation, one turn after another; events that come while "
                        + "its turn runs wait and go together as the next turn. Omit for a new conversation at every "
                        + "event. An empty string on update removes it"));
        properties.put("titlePath", Map.of("type", "string", "maxLength", TriggerService.MAX_PATH, "description",
                "Any source: JSON Pointer in the event's item to the text that titles its conversation, e.g. "
                        + "/issue/title; one line, cut at 60 characters. Without it, or when the item has no text or "
                        + "number there, the title is the trigger's name. A conversation it already opened that still "
                        + "has the trigger's name as its title takes the new one at its next event; a title a person "
                        + "gave stays. An empty string on update removes it"));
        properties.put("endPath", Map.of("type", "string", "maxLength", TriggerService.MAX_PATH, "description",
                "Any source, needs targetKeyPath: JSON Pointer in the event's item to a value that is true when what the "
                        + "event is about is over, e.g. /issue/done. Such an item runs no turn: the conversation this "
                        + "trigger keeps for that target is deleted, once no turn runs or waits for the person in it, no "
                        + "event waits for it, and the person has seen the answers to what they typed there. Without it "
                        + "conversations stay until the person deletes them. An empty string on update removes it"));
        properties.put("orchestrator", Map.of("type", "string", "enum", List.of("native", "claude", "codex", "default"),
                "description", "What runs the conversations this trigger opens. native: the agent's own loop with a "
                        + "registered model; claude or codex: Claude Code or Codex with this agent's tools. Omit on create "
                        + "to follow the deployment's default; on update, default sets it back to that. If the "
                        + "orchestrator cannot stand when the trigger fires, that fire fails with the reason"));
        properties.put("model", Map.of("type", "string", "maxLength", 255, "description", "Optional, only when the "
                + "person asked for a model; needs orchestrator (given now or already set). For claude or codex, the model "
                + "name that orchestrator itself uses; for native, a registered model's name. Omit to use the deployment's "
                + "setting; on update 'default' drops it. Changing orchestrator drops it too. Applies to conversations "
                + "opened from then on"));
        properties.put("effort", Map.of("type", "string", "enum", List.of("none", "low", "medium", "high", "default"),
                "description", "Optional reasoning effort, under the same rules as model; claude has no none"));
        properties.put("mergeBlocked", Map.of("type", "boolean", "description", "The merge block of the conversations "
                + "this trigger opens: on, their gh and git cannot merge a pull request or write to a default branch. Off "
                + "unless the person asks for it. In a conversation whose own merge block is on, a trigger created, "
                + "changed, switched on or re-keyed here is always blocked and cannot be set to false"));
        properties.put("skill", Map.of("type", "string", "maxLength", TriggerService.MAX_SKILL, "description",
                "Optional. The name of the Skill each opened turn loads first — one of the Skills offered to this "
                        + "person in this turn (Skill tool); an empty string on update removes it"));
        properties.put("message", Map.of("type", "string", "maxLength", TriggerService.MAX_MESSAGE, "description",
                "Instruction placed in each opened turn's first message (after the Skill line when a Skill is set); "
                        + "required if skill is omitted; an empty string on update removes it. The turn opens in another "
                        + "conversation that does not see this one, so write all it needs: what to do or say, and on what"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("op"));
        schema.put("properties", properties);
        return ToolDefinition.builder()
                .name(NAME)
                .description("Creates, changes, deletes, switches on or off, or renews the call key of one of this "
                        + "person's own Conversation Triggers (see ListTriggers). Every op puts up a confirmation "
                        + "card and writes only if the person approves it (CONFIRMATION_REJECTED: they declined, "
                        + "nothing changed — do not call again unless they ask). A trigger's turns run as the person: "
                        + "with their identity, model and permissions, in a conversation of theirs — a new one at each "
                        + "event, or one per target with targetKeyPath — and a write "
                        + "that needs confirmation waits for them. Refused before any card when a value is wrong: "
                        + "name 1-200 characters, skill not one this person can load, a cron that is not 6 fields or "
                        + "fires closer than 15 minutes apart, a ONCE time that has passed, message over 20,000 characters, an MCP source that cannot be read as given "
                        + "(it is read once to check), or a 21st trigger (20 "
                        + "per person). A trigger switched off after 5 failed fires or reads in a row shows why in "
                        + "ListTriggers; enable switches it on again. A ONCE trigger that has run is off: give it a new "
                        + "time with update, then enable it. create and rotateKey of a CALL trigger show "
                        + "the new call key to the person on the card once, never to you — the result has only its last 4 "
                        + "characters: tell the person to copy it from the card, and that "
                        + "the outside system calls POST /api/triggers/{triggerId}/fire with header X-Trigger-Key "
                        + "and a JSON body of at most 16 KB, at most once per 60 seconds")
                .parameters(schema)
                .build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        if (person == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "No person opened this turn.");
        }
        String op = text(arguments, "op");
        if (op == null || !OPS.contains(op)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "op must be one of " + OPS);
        }
        try {
            if ("create".equals(op)) {
                return create(control, toolCallId, arguments);
            }
            Long id = id(arguments);
            if (id == null) {
                return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "'triggerId' is required for op " + op);
            }
            QuringTrigger trigger = service.owned(person, id);
            return switch (op) {
                case "update" -> update(control, toolCallId, trigger, arguments);
                case "delete" -> confirm(control, toolCallId, ConfirmCard.lines(List.of(
                        Words.say("card.trigger.delete", "name", trigger.getName()),
                        Words.say("card.trigger.delete.keeps"))), () -> {
                            service.delete(person, id);
                            return done("Trigger '" + trigger.getName() + "' deleted", null);
                        });
                case "enable" -> enable(control, toolCallId, trigger);
                case "disable" -> !trigger.on() ? noOp("already off")
                        : confirm(control, toolCallId, card(List.of(
                                Words.say("card.trigger.disable", "name", trigger.getName())),
                                List.of(change("trigger.enabled", true, false)), null),
                                () -> done("Trigger switched off", service.disable(person, id)));
                default -> rotate(control, toolCallId, trigger);
            };
        } catch (TriggerRefused e) {
            return refused(e);
        }
    }

    private String enable(WorkflowControl control, String toolCallId, QuringTrigger trigger) {
        if (trigger.on()) {
            return noOp("already on");
        }
        service.checkEnable(trigger);
        boolean block = conversationBlocked.getAsBoolean() && !trigger.blocksMerge();
        List<String> says = new ArrayList<>();
        says.add(Words.say("card.trigger.enable", "name", trigger.getName()));
        says.add(trigger.getSourceKind() == TriggerSourceKind.ONCE
                ? Words.say("card.trigger.firesOnceAt", "time", seoul(trigger.getNextFireAt()))
                : Words.say("card.trigger.fromNowOn"));
        List<ConfirmCard.Change> rows = new ArrayList<>(List.of(change("trigger.enabled", false, true)));
        if (block) {
            carryBlock(rows, says);
        }
        return confirm(control, toolCallId, card(says, rows, null), () -> {
            if (block) {
                service.blockMerge(person, trigger.getTriggerId());
            }
            return done("Trigger switched on", service.enable(person, trigger.getTriggerId()));
        });
    }

    private String create(WorkflowControl control, String toolCallId, Map<String, Object> arguments) {
        TriggerSourceKind source = source(arguments);
        Boolean asked = mergeBlocked(arguments);
        boolean carried = conversationBlocked.getAsBoolean();
        TriggerService.Draft checked = service.checkCreate(person, universeId, new TriggerService.Draft(
                text(arguments, "name"), source, scope(arguments), text(arguments, "cron"), skill(arguments),
                raw(arguments, "message"), text(arguments, "orchestrator"), raw(arguments, "eventKeyPath"),
                raw(arguments, "targetKeyPath"), mcp(arguments), oneTime(arguments), text(arguments, "model"),
                text(arguments, "effort"), raw(arguments, "titlePath"), raw(arguments, "endPath"))
                .withMergeBlocked(carried ? Boolean.TRUE : asked));
        List<String> says = new ArrayList<>();
        says.add(Words.say("card.trigger.create", "name", checked.name()));
        says.add(checked.targetKeyPath() == null ? Words.say("card.trigger.opensNew")
                : Words.say("card.trigger.keepsOne", "path", checked.targetKeyPath()));
        List<ConfirmCard.Change> rows = new ArrayList<>();
        switch (checked.source()) {
            case TURN_ENDED -> rows.add(change("trigger.event", null, turns(checked.scope())));
            case SCHEDULE -> rows.add(change("trigger.when", null, schedule(checked.cron())));
            case CALL -> rows.add(change("trigger.event", null, CardValue.word("trigger.call")));
            case ONCE -> {
                rows.add(change("trigger.when", null, when(checked.fireAt(), afterMinutes(arguments))));
                says.add(Words.say("card.trigger.onceThenOff"));
            }
            case MCP -> mcpRows(rows, says, null, checked.mcp());
            case UNREAD -> throw TriggerRefused.invalid("a newer version of this server made this trigger");
        }
        changed(rows, "trigger.eventKeyPath", null, checked.eventKeyPath());
        if (checked.eventKeyPath() != null) {
            says.add(Words.say("card.trigger.sameValueOnce"));
        }
        changed(rows, "trigger.targetKeyPath", null, checked.targetKeyPath());
        changed(rows, "trigger.titlePath", null, checked.titlePath());
        changed(rows, "trigger.endPath", null, checked.endPath());
        changed(rows, "trigger.skill", null, checked.skill());
        if (checked.orchestrator() != null) {
            rows.add(change("trigger.orchestrator", null, CardValue.code("orchestrator", checked.orchestrator())));
        }
        changed(rows, "trigger.model", null, service.modelLabel(checked.model()));
        if (checked.effort() != null) {
            rows.add(change("trigger.effort", null, CardValue.code("effort", checked.effort())));
        }
        if (carried) {
            carryBlock(rows, says);
        } else if (Boolean.TRUE.equals(checked.mergeBlocked())) {
            rows.add(change("mergeBlocked", null, true));
        }
        ConfirmCard card = card(says, rows, checked.endPath() == null ? null : deletes(checked.endPath()));
        if (!checked.message().isEmpty()) {
            card = card.withSections(List.of(new Entry.Confirmation.Section(Words.say("card.section.triggerMessage"), null,
                    checked.message())));
        }
        if (checked.source() == TriggerSourceKind.CALL) {
            return confirmIssuing(control, toolCallId, card, secrets -> {
                TriggerService.Created created = service.create(person, universeId, checked);
                secrets.issue(CALL_KEY, created.callKey());
                return keyIssued("Trigger created and switched on", created.trigger());
            });
        }
        return confirm(control, toolCallId, card, () -> done("Trigger created and switched on",
                service.create(person, universeId, counted(checked, arguments)).trigger()));
    }

    private String update(WorkflowControl control, String toolCallId, QuringTrigger trigger,
                          Map<String, Object> arguments) {
        Boolean asked = mergeBlocked(arguments);
        boolean carried = conversationBlocked.getAsBoolean();
        TriggerService.Draft given = service.checkUpdate(trigger, new TriggerService.Draft(text(arguments, "name"),
                source(arguments), scope(arguments), text(arguments, "cron"), skill(arguments),
                raw(arguments, "message"), text(arguments, "orchestrator"), raw(arguments, "eventKeyPath"),
                raw(arguments, "targetKeyPath"), mcp(arguments), oneTime(arguments), text(arguments, "model"),
                text(arguments, "effort"), raw(arguments, "titlePath"), raw(arguments, "endPath"))
                .withMergeBlocked(asked));
        List<String> says = new ArrayList<>();
        says.add(Words.say("card.trigger.update", "name", trigger.getName()));
        List<ConfirmCard.Change> rows = new ArrayList<>();
        String warning = null;
        if (given.name() != null) {
            rows.add(change("name", trigger.getName(), given.name()));
        }
        if (given.scope() != null) {
            rows.add(change("trigger.event", turns(trigger.getTurnScope()), turns(given.scope())));
        }
        if (given.cron() != null) {
            rows.add(change("trigger.when", schedule(trigger.getCron()), schedule(given.cron())));
        }
        if (given.fireAt() != null) {
            rows.add(change("trigger.when", trigger.getNextFireAt() == null ? null : seoul(trigger.getNextFireAt()),
                    when(given.fireAt(), afterMinutes(arguments))));
        }
        if (given.mcp() != null) {
            mcpRows(rows, says, trigger.mcp(), given.mcp());
        }
        if (given.eventKeyPath() != null) {
            rows.add(change("trigger.eventKeyPath", orNone(trigger.getEventKeyPath()), orNone(given.eventKeyPath())));
            if (!given.eventKeyPath().isEmpty()) {
                says.add(Words.say("card.trigger.sameValueOnce"));
            }
        }
        if (given.targetKeyPath() != null) {
            rows.add(change("trigger.targetKeyPath", orNone(trigger.getTargetKeyPath()), orNone(given.targetKeyPath())));
        }
        if (given.titlePath() != null) {
            rows.add(change("trigger.titlePath", orNone(trigger.getTitlePath()), orNone(given.titlePath())));
        }
        if (given.endPath() != null) {
            rows.add(change("trigger.endPath", orNone(trigger.getEndPath()), orNone(given.endPath())));
            if (given.endPath().isEmpty()) {
                says.add(Words.say("card.trigger.deletesNoMore"));
            } else {
                warning = deletes(given.endPath());
            }
        }
        if (given.skill() != null) {
            rows.add(change("trigger.skill", trigger.getSkill(), orNone(given.skill())));
        }
        if (given.orchestrator() != null) {
            rows.add(change("trigger.orchestrator", CardValue.code("orchestrator", orDefault(trigger.getOrchestrator())),
                    CardValue.code("orchestrator", given.orchestrator())));
        }
        boolean moved = given.orchestrator() != null;
        if (given.model() != null || moved && trigger.getModel() != null) {
            rows.add(change("trigger.model", model(trigger.getModel()), model(given.model())));
        }
        if (given.effort() != null || moved && trigger.getEffort() != null) {
            rows.add(change("trigger.effort", CardValue.code("effort", orDefault(trigger.getEffort())),
                    CardValue.code("effort", orDefault(given.effort()))));
        }
        if (given.message() != null) {
            rows.add(change("trigger.message", orNone(service.message(trigger.getTriggerId())), orNone(given.message())));
        }
        if (given.mergeBlocked() != null) {
            rows.add(change("mergeBlocked", trigger.blocksMerge(), given.mergeBlocked()));
        }
        if (rows.isEmpty()) {
            return noOp("the given values already match the trigger");
        }
        // 차단된 대화가 고친 트리거는 차단을 켠 채다 — 고친 말이 차단 없는 대화에서 돌지 않게.
        boolean block = carried && !trigger.blocksMerge();
        TriggerService.Draft changes = block ? given.withMergeBlocked(true) : given;
        if (block && given.mergeBlocked() == null) {
            carryBlock(rows, says);
        }
        return confirm(control, toolCallId, card(says, rows, warning),
                () -> done("Trigger updated", service.update(person, trigger.getTriggerId(),
                        counted(changes, arguments))));
    }

    private String rotate(WorkflowControl control, String toolCallId, QuringTrigger trigger) {
        if (trigger.getSourceKind() != TriggerSourceKind.CALL) {
            throw TriggerRefused.invalid("only a trigger with source CALL has a call key");
        }
        boolean block = conversationBlocked.getAsBoolean() && !trigger.blocksMerge();
        List<String> says = new ArrayList<>();
        says.add(Words.say("card.trigger.rotate", "name", trigger.getName()));
        says.add(Words.say("card.trigger.rotate.ends"));
        List<ConfirmCard.Change> rows = new ArrayList<>(List.of(change("trigger.callKey",
                CardValue.word("trigger.keyEnding", "last4", trigger.getCallKeyLast4()), CardValue.word("trigger.newKey"))));
        if (block) {
            carryBlock(rows, says);
        }
        return confirmIssuing(control, toolCallId, card(says, rows, null), secrets -> {
            if (block) {
                service.blockMerge(person, trigger.getTriggerId());
            }
            secrets.issue(CALL_KEY, service.rotateKey(person, trigger.getTriggerId()));
            return keyIssued("Call key renewed", service.owned(person, trigger.getTriggerId()));
        });
    }

    private interface Write {
        String run();
    }

    private static ConfirmCard card(List<String> says, List<ConfirmCard.Change> rows, String warning) {
        return new ConfirmCard(says, rows, warning, List.of());
    }

    private static void carryBlock(List<ConfirmCard.Change> rows, List<String> says) {
        rows.add(change("mergeBlocked", false, true));
        says.add(Words.say("card.trigger.blockCarried"));
    }

    private String confirm(WorkflowControl control, String toolCallId, ConfirmCard card, Write write) {
        return gate.confirmThenWrite(control, toolCallId, NAME, card, secrets -> {
            try {
                return write.run();
            } catch (TriggerRefused e) {
                return refused(e);
            }
        });
    }

    /** 새 호출 key 를 내는 쓰기 — key 는 카드를 누른 사람에게만 가고 결과 글에는 끝 4자만 있다. */
    private String confirmIssuing(WorkflowControl control, String toolCallId, ConfirmCard card,
                                  Function<CardSecrets, String> write) {
        List<String> says = new ArrayList<>(card.summary());
        says.add(IssuedWords.before(CALL_KEY));
        return gate.confirmThenWrite(control, toolCallId, NAME, new ConfirmCard(says, card.changes(), card.warning(),
                List.of(), List.of(CALL_KEY)).withSections(card.sections()), secrets -> {
                    try {
                        return write.apply(secrets);
                    } catch (TriggerRefused e) {
                        return refused(e);
                    }
                });
    }

    private String done(String message, QuringTrigger trigger) {
        return ToolResponse.success(trigger == null ? Map.of("message", message) : view(message, trigger));
    }

    private Map<String, Object> view(String message, QuringTrigger trigger) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", message);
        Map<String, Object> shown = ListTriggersTool.view(trigger, service.message(trigger.getTriggerId()), zone);
        if (trigger.getModel() != null) {
            shown.put("model", service.modelLabel(trigger.getModel()));
        }
        data.put("trigger", shown);
        return data;
    }

    private String keyIssued(String message, QuringTrigger trigger) {
        Map<String, Object> data = view(message, trigger);
        data.put("callKeyNote", "The card showed the person the " + CALL_KEY + " once; you do not have it. The outside "
                + "system calls POST /api/triggers/" + trigger.getTriggerId() + "/fire with header "
                + TriggerCallController.KEY_HEADER + ": <the " + CALL_KEY + "> and a JSON body of at most "
                + TriggerCalls.MAX_BODY_BYTES / 1024 + " KB (or none), at most once per "
                + TriggerCalls.MIN_GAP.toSeconds() + " seconds");
        return ToolResponse.success(data);
    }

    private static String noOp(String why) {
        return ToolResponse.error(ToolResponse.NO_OP_EDIT, "Nothing to change — " + why + ". Nothing was written.");
    }

    private static String refused(TriggerRefused e) {
        String code = TriggerRefused.NOT_FOUND.equals(e.code()) ? ToolResponse.INVALID_ARGUMENT
                : TriggerRefused.LIMIT.equals(e.code()) ? ToolResponse.PRECONDITION_NOT_MET
                : ToolResponse.INVALID_ARGUMENT;
        return ToolResponse.error(code, e.getMessage() + ". Nothing was written.");
    }

    /** @return 대지 않았으면 null */
    private Boolean mergeBlocked(Map<String, Object> arguments) {
        Object given = arguments.get("mergeBlocked");
        if (given == null) {
            return null;
        }
        if (!(given instanceof Boolean on)) {
            throw TriggerRefused.invalid("mergeBlocked must be true or false");
        }
        if (!on && conversationBlocked.getAsBoolean()) {
            throw TriggerRefused.invalid("the merge block is on in this conversation, so no trigger is unblocked from "
                    + "here; the person turns it off here first, or asks in another conversation");
        }
        return on;
    }

    private String skill(Map<String, Object> arguments) {
        String given = raw(arguments, "skill");
        if (given == null) {
            return null;
        }
        if (given.isBlank()) {
            return "";
        }
        String key = given.strip().toLowerCase(Locale.ROOT);
        for (String s : skills) {
            if (s.strip().toLowerCase(Locale.ROOT).equals(key)) {
                return s.strip();
            }
        }
        List<String> offered = skills.stream().sorted().limit(SKILLS_SHOWN).toList();
        throw TriggerRefused.invalid("'" + given + "' is not a Skill this person can load; the Skills offered now are "
                + offered);
    }

    private LocalDateTime oneTime(Map<String, Object> arguments) {
        return service.oneTime(text(arguments, "fireAt"), afterMinutes(arguments));
    }

    private static Integer afterMinutes(Map<String, Object> arguments) {
        Object given = arguments.get("afterMinutes");
        if (given != null && !(given instanceof Integer)) {
            throw TriggerRefused.invalid("afterMinutes must be a whole number of minutes");
        }
        return (Integer) given;
    }

    // 분은 승인한 때부터 센다 — 카드가 기다린 만큼 줄거나 지나 버리지 않는다. 그래서 카드도 시각이 아니라 분을 말한다.
    private TriggerService.Draft counted(TriggerService.Draft approved, Map<String, Object> arguments) {
        return afterMinutes(arguments) == null ? approved : approved.withFireAt(oneTime(arguments));
    }

    private static Object when(LocalDateTime fireAt, Integer afterMinutes) {
        return afterMinutes == null ? seoul(fireAt) : CardValue.word("trigger.afterMinutes", "count", afterMinutes);
    }

    private static String seoul(LocalDateTime utc) {
        return CARD_TIME.format(TriggerSchedules.seoul(utc)) + SEOUL;
    }

    private static Object schedule(String cron) {
        String said = CronSaid.of(cron);
        return said == null ? cron + SEOUL : CardValue.coded(cron, said + SEOUL);
    }

    private static CardValue turns(TurnScope scope) {
        return scope == TurnScope.UNIVERSE ? CardValue.word("trigger.turnsUniverse") : CardValue.word("trigger.turnsMine");
    }

    /** @param now 지금의 설정. 새 트리거면 null */
    private static void mcpRows(List<ConfirmCard.Change> rows, List<String> says, McpSettings now, McpSettings next) {
        McpSettings was = now == null ? new McpSettings(null, null, null, null, null, null, null, null) : now;
        says.add(Words.say("card.trigger.readsAsYou"));
        if (next.tool() != null) {
            says.add(next.resource() == null ? Words.say("card.trigger.callsUnasked")
                    : Words.say("card.trigger.callsWhileUnsubscribed"));
        }
        List.of(change("trigger.server", was.server(), next.server()),
                change("trigger.resource", was.resource(), next.resource()),
                change("trigger.tool", was.tool(), next.tool()),
                change("trigger.toolArguments", was.arguments(), next.arguments()),
                change("trigger.pollMinutes", every(was), every(next)),
                change("trigger.itemsPath", items(was.itemsPath()), items(next.itemsPath())),
                change("trigger.cursorPath", was.cursorPath(), next.cursorPath()),
                change("trigger.cursorArgument", was.cursorArgument(), next.cursorArgument())).forEach(row -> {
                    if (!row.from().equals(row.to())) {
                        rows.add(row);
                    } else if (!row.to().equals(CardValue.none().raw())) {
                        rows.add(row.unchanged());
                    }
                });
    }

    private static CardValue every(McpSettings s) {
        return s.tool() == null || s.pollMinutes() == null ? null
                : CardValue.word("trigger.everyMinutes", "count", s.pollMinutes());
    }

    private static Object items(String path) {
        return path != null && path.isEmpty() ? CardValue.word("trigger.wholeResult") : path;
    }

    // 이 줄을 승인하는 것이 저절로 지우는 데 대한 동의다 — 언제 무엇이 지워지는지를 다 적는다.
    private static String deletes(String endPath) {
        return Words.say("card.trigger.deletes", "path", endPath);
    }

    private Object model(String model) {
        return model == null || TriggerService.DEFAULT_CHOICE.equals(model) ? CardValue.word("trigger.defaultModel")
                : service.modelLabel(model);
    }

    private static String orDefault(String value) {
        return value == null ? "default" : value;
    }

    private static String orNone(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    /** @return MCP 의 칸을 하나도 대지 않았으면 null */
    private static McpSettings mcp(Map<String, Object> arguments) {
        Integer poll = null;
        Object given = arguments.get("pollMinutes");
        if (given instanceof Number n) {
            poll = n.intValue();
        } else if (given != null) {
            throw TriggerRefused.invalid("pollMinutes must be a whole number of minutes");
        }
        String sent = null;
        Object args = arguments.get("toolArguments");
        if (args instanceof Map<?, ?> map) {
            sent = map.isEmpty() ? "" : JsonMappers.DEFAULT.valueToTree(map).toString();
        } else if (args != null) {
            throw TriggerRefused.invalid("toolArguments must be a JSON object");
        }
        McpSettings mcp = new McpSettings(text(arguments, "server"), raw(arguments, "resource"), raw(arguments, "tool"),
                sent, poll, raw(arguments, "itemsPath"), raw(arguments, "cursorPath"), raw(arguments, "cursorArgument"));
        return mcp.equals(new McpSettings(null, null, null, null, null, null, null, null)) ? null : mcp;
    }

    private static TriggerSourceKind source(Map<String, Object> arguments) {
        String s = text(arguments, "source");
        if (s == null) {
            return null;
        }
        try {
            TriggerSourceKind kind = TriggerSourceKind.valueOf(s.strip().toUpperCase(Locale.ROOT));
            if (kind != TriggerSourceKind.UNREAD) {
                return kind;
            }
        } catch (IllegalArgumentException ignored) {
            // 아래에서 거절한다.
        }
        throw TriggerRefused.invalid("source must be TURN_ENDED, SCHEDULE, ONCE, CALL or MCP");
    }

    private static TurnScope scope(Map<String, Object> arguments) {
        String s = text(arguments, "scope");
        if (s == null) {
            return null;
        }
        try {
            TurnScope scope = TurnScope.valueOf(s.strip().toUpperCase(Locale.ROOT));
            if (scope != TurnScope.UNREAD) {
                return scope;
            }
        } catch (IllegalArgumentException ignored) {
            // 아래에서 거절한다.
        }
        throw TriggerRefused.invalid("scope must be mine or universe");
    }

    private static Long id(Map<String, Object> arguments) {
        Object v = arguments.get("triggerId");
        if (v instanceof Number n) {
            return n.longValue();
        }
        if (v instanceof String s && !s.isBlank()) {
            try {
                return Long.parseLong(s.strip());
            } catch (NumberFormatException e) {
                throw TriggerRefused.notFound();
            }
        }
        return null;
    }

    static String text(Map<String, Object> arguments, String key) {
        Object v = arguments.get(key);
        return v instanceof String s && !s.isBlank() ? s : null;
    }

    // 빈 글도 뜻이 있다 — message 의 "" 는 지우라는 말이다.
    private static String raw(Map<String, Object> arguments, String key) {
        return arguments.get(key) instanceof String s ? s : null;
    }
}
