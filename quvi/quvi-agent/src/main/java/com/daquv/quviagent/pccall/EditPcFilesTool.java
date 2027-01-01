package com.daquv.quviagent.pccall;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.settings.PcFileSettings;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.workspace.Workspace;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 그 사람의 PC 에 파일을 저장하고, 새로 만들고, 옮기고, 휴지통에 넣고, 되돌리고, 연다(PCF-C1) — 저장하는 내용은 언제나 작업 공간의 파일이다. 그리고 그 PC 에서 무엇을 막을지 — 더하기는 곧바로 하고, 빼기는 사람이 앱의 창에서만 한다(PCF-I2) — 그리고 연 자리를 거두기(PCF-I19) — 이
 * 셋은 기능이 꺼진 배포에서도 선다.
 */
@Slf4j
@RequiredArgsConstructor
public final class EditPcFilesTool implements ToolHandler {

    public static final String NAME = "EditPcFiles";

    private static final int MAX_WORDS = 200;
    private static final List<String> CHANGES = List.of("save", "create", "move", "delete", "undo", "open");
    private static final String CHANGE_OPS = "save: put a workspace file's content in the place of a file on the PC that this conversation read. "
            + "create: make a new file there. move: put a file elsewhere on the PC or give it another name. delete: put a file in the PC's "
            + "recycle bin. undo: take back a save, a move or a delete. open: open a file in the PC's own program, on the "
            + "person's screen. ";
    private static final String CHANGE_WORDS = "Saves files to the person's own PC and opens them there. To change a file: read it with "
            + "ReadPcFiles, make the changed copy under outputs/, check it, then save that copy to the same path. Change only what was asked and "
            + "keep the rest of the file, its formulas and formatting included. The person may be asked in the app, and while a program such as a "
            + "spreadsheet holds the file the save waits for them to close it, up to ten minutes. The result says what became of it - tell the "
            + "person that, never more. Open a file only when they asked to see it. Move or delete a file only when "
            + "the person asked for that; both take one file, never a folder. ";
    private static final Map<String, String> BESIDE = Map.of(
            "held", "Another program kept the file open for ten minutes",
            "changed", "The person changed the file since",
            "same-part", "The person changed the same part",
            "stands", "Another file stands there now",
            "readonly", "The file is marked read-only",
            "names", "The file has other names that lead to it",
            "attached", "The file has permissions or an encryption of its own that a new content would lose");

    private static final String NOT_TOLD = "That path is in no granted place, so whether anything is there, and so whether it was blocked, is not "
            + "told here. Do not say it was blocked: tell the person that the app's window of blocked folders shows it, and that unblock opens that window.";

    private final PcCallWait wait;
    private final PcFileTools pc;
    private final String person;
    private final String sessionId;
    private final Workspace files;
    // 이 턴에 PC 의 파일을 바꿀 수 있는가. 턴 도중에 바뀌지 않는다.
    private final boolean changes;

    /** @param changes 저장·새로 만들기·되돌리기·열기도 밝히는가 */
    static ToolDefinition definition(boolean changes) {
        Map<String, Object> props = new LinkedHashMap<>();
        List<String> ops = new ArrayList<>(changes ? CHANGES : List.of());
        ops.addAll(List.of("withdraw", "block", "unblock"));
        if (changes) {
            props.put("file", Map.of("type", "string", "description", "save, create: the workspace file whose content goes to the PC, such as "
                    + "outputs/plan.xlsx"));
            props.put("version", Map.of("type", "string", "description", "undo: the version a save, a move or a delete told"));
            props.put("to", Map.of("type", "string", "description", "move: the file's whole new path, its name included"));
            props.put("why", Map.of("type", "string", "maxLength", MAX_WORDS, "description", "save, create, move, delete, undo: what changes, one line the "
                    + "person may read when asked, in their language"));
            props.put("beside", Map.of("type", "boolean", "description", "save: true only when you read the file again after 'changed' and "
                    + "the person changed the very part you changed - the new content goes beside theirs under another name"));
        }
        props.put("op", Map.of("type", "string", "enum", ops,
                "description", (changes ? CHANGE_OPS : "") + "withdraw: end the person's grant of a place. block: add a folder or file to the person's blocked list. unblock: bring up the desktop app's "
                        + "window of blocked folders, where only the person can take one off"));
        props.put("path", Map.of("type", "string", "description", (changes ? "save, move, delete, open: the file's path or ref as ReadPcFiles took it. create: the whole path of the new file, "
                + "its name included. " : "") + "block: the absolute path on the person's PC. withdraw: the granted "
                + "place's path"));
        props.put("grant", Map.of("type", "string", "description", "withdraw: the grant's id, as ReadPcFiles told it, instead of path"));
        return ToolDefinition.builder().name(NAME)
                .description((changes ? CHANGE_WORDS : "") + "Changes which folders and files on this person's own PC agents reach. withdraw ends a grant at once, when the "
                        + "person asks for it; it cannot grant - to ask for a place, use ReadPcFiles. block takes effect at "
                        + "once, without a question, also before file reading is turned on; block only what the person named. A refusal does not tell a place that is "
                        + "not there from one already blocked, and for a path in no granted place only the app's window tells whether it was blocked. To "
                        + "see the list, pick folders themselves, or unblock one, use unblock: it only opens the app's window on "
                        + "their screen, and the list itself is never told here. Browser data, certificates, program and system "
                        + "folders are blocked from the start and cannot be unblocked." + (changes ? "" : " This tool changes no file"))
                .parameters(Map.of("type", "object", "required", List.of("op"), "additionalProperties", false, "properties", props)).build();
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
        ObjectNode args = JsonMappers.DEFAULT.createObjectNode();
        String path = text(arguments, "path");
        String op = String.valueOf(arguments.get("op"));
        if (CHANGES.contains(op)) {
            return change(control, toolCallId, op, path, arguments);
        }
        if ("withdraw".equals(arguments.get("op"))) {
            String grant = text(arguments, "grant");
            if (grant.isEmpty() == path.isEmpty()) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "withdraw takes either grant or path");
            }
            args.put("id", grant.isEmpty() ? null : grant).put("path", path.isEmpty() ? null : path);
            PcCallWait.Ended ended = wait.run(control, toolCallId, PcCalls.PC_GRANT_WITHDRAW, PcFileTools.READS, args);
            return ended.error() != null ? ended.error()
                    : ToolResponse.success(Map.of("withdrawn", ended.said().path("withdrawn").asInt()));
        }
        if ("unblock".equals(arguments.get("op"))) {
            PcCallWait.Ended shown = wait.run(control, toolCallId, PcCalls.PC_FILE_LISTS, PcFileTools.BLOCKS, args);
            return shown.error() != null ? shown.error() : ToolResponse.success(Map.of("shown", true, "notice",
                    "The app's window of blocked folders is open on the person's PC. Nothing was unblocked: the person does it there."));
        }
        if (!"block".equals(arguments.get("op"))) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "op must be " + (changes ? "save, create, move, delete, undo, open, " : "")
                    + "withdraw, block or unblock");
        }
        if (path.isEmpty()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "path is required to block");
        }
        PcFileSettings.Policy policy = pc.policy();
        args.put("path", path).set("policy", PcFileTools.policy(policy, policy.maxBytes()));
        PcCallWait.Ended blocked = wait.run(control, toolCallId, PcCalls.PC_FILE_BLOCK, PcFileTools.BLOCKS, args);
        if (blocked.error() != null) {
            return blocked.error();
        }
        // 허용하지 않은 자리는 무엇이 있는지 드러나지 않게, 막혔는지를 앱의 창에서만 말한다.
        return blocked.said().path("toldInWindow").asBoolean() ? ToolResponse.success(Map.of("asked", true, "notice", NOT_TOLD))
                : ToolResponse.success(Map.of("blocked", true));
    }

    private String change(WorkflowControl control, String toolCallId, String op, String path, Map<String, Object> arguments) {
        PcFileSettings.Policy policy = pc.policy();
        if (!changes || !policy.on() || policy.readingOnly()) {
            return ToolResponse.error(ToolResponse.NOT_CONFIGURED, "This deployment does not change files on a PC now. Nothing was changed; the "
                    + "result is in the workspace, where the person can download it");
        }
        if (!pc.linked(person)) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET,
                    "No desktop app of this person is linked now - ask them to open it and sign in. Nothing was changed on the PC");
        }
        ObjectNode args = JsonMappers.DEFAULT.createObjectNode();
        args.set("about", pc.about(person, sessionId));
        args.set("policy", PcFileTools.policy(policy, policy.maxBytes()));
        if ("open".equals(op)) {
            if (path.isEmpty()) {
                return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "path is required to open");
            }
            return told(wait.run(control, toolCallId, PcCalls.PC_FILE_OPEN, PcFileTools.CHANGES, args.put("path", path)));
        }
        String why = text(arguments, "why");
        if (why.isEmpty() || why.length() > MAX_WORDS || why.chars().anyMatch(Character::isISOControl)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "why must be one line of 1 to " + MAX_WORDS + " characters");
        }
        args.put("why", why).put("turn", control == null ? toolCallId : control.workflowId());
        if ("undo".equals(op)) {
            String version = text(arguments, "version");
            Optional<PcCalls.Move> moved = wait.calls().moveOf(sessionId, person, version);
            if (moved.isPresent()) {
                return told(wait.run(control, toolCallId, PcCalls.PC_FILE_MOVE, PcFileTools.MOVES,
                        args.put("path", moved.get().path()).put("to", moved.get().from()).put("undo", true)));
            }
            if (!version.isEmpty() && wait.calls().deleted(sessionId, person, version)) {
                return told(wait.run(control, toolCallId, PcCalls.PC_FILE_UNDELETE, PcFileTools.DELETES, args.put("deleted", version)));
            }
            Optional<String> place = wait.calls().placeOf(sessionId, person, version);
            Optional<String> left = place.flatMap(at -> wait.calls().lastLeft(sessionId, person, at));
            if (left.isEmpty()) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "version must be one a save, a move or a delete in this conversation told");
            }
            return told(wait.run(control, toolCallId, PcCalls.PC_FILE_UNDO, PcFileTools.CHANGES,
                    args.put("version", version).put("readAs", left.get())));
        }
        if ("delete".equals(op) || "move".equals(op)) {
            String to = text(arguments, "to");
            if (path.isEmpty() || "move".equals(op) && to.isEmpty()) {
                return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, ("move".equals(op) ? "path and to are" : "path is") + " required to " + op);
            }
            args.put("path", path);
            return told("move".equals(op) ? wait.run(control, toolCallId, PcCalls.PC_FILE_MOVE, PcFileTools.MOVES, args.put("to", to))
                    : wait.run(control, toolCallId, PcCalls.PC_FILE_DELETE, PcFileTools.DELETES, args));
        }
        String file = text(arguments, "file");
        if (path.isEmpty() || file.isEmpty()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "path and file are required to " + op);
        }
        args.put("path", path);
        if ("save".equals(op)) {
            Optional<String> seen = wait.calls().lastSeen(sessionId, person, path);
            if (seen.isEmpty()) {
                return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "This conversation has not read that file. Read it with "
                        + "ReadPcFiles, make the change on that copy, then save. For a file that is not there yet use create");
            }
            args.put("readAs", seen.get()).put("samePart", Boolean.TRUE.equals(arguments.get("beside")));
        }
        return send(control, toolCallId, "save".equals(op) ? PcCalls.PC_FILE_SAVE : PcCalls.PC_FILE_CREATE, args, file, policy);
    }

    private String send(WorkflowControl control, String toolCallId, String kind, ObjectNode args, String name, PcFileSettings.Policy policy) {
        Path copy = null;
        try {
            Optional<Path> source = files.resolve(person, sessionId, name).filter(Files::isRegularFile);
            if (source.isEmpty()) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "There is no such file in the workspace: " + name);
            }
            copy = wait.calls().copyOf(source.get());
            long size = Files.size(copy);
            if (policy.maxBytes() != null && size > policy.maxBytes()) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "The file is larger than the " + policy.maxBytes()
                        + " bytes this deployment lets go to a PC. Nothing was changed");
            }
            args.put("size", size).put("sha256", PcCallFiles.sha256(copy));
            return told(wait.run(control, toolCallId, kind, PcFileTools.CHANGES, args, copy));
        } catch (IOException e) {
            log.warn("[pc-call] a workspace file could not be sent: {}", e.toString());
            return ToolResponse.error(ToolResponse.FILE_READ_ERROR, "The workspace file could not be read. Nothing was changed on the PC");
        } finally {
            // 호출이 가져갔으면 여기에는 없다.
            if (copy != null) {
                try {
                    Files.deleteIfExists(copy);
                } catch (IOException e) {
                    log.warn("[pc-call] a copy could not be deleted: {}", e.toString());
                }
            }
        }
    }

    private static String told(PcCallWait.Ended ended) {
        if (ended.error() != null) {
            return ended.error();
        }
        String did = ended.said().path("did").asText("");
        String notice = switch (did) {
            case "saved" -> "The file on the PC now has the new content. What stood before is kept on that PC: undo with this version brings "
                    + "it back. Tell the person it was saved and that they can ask to undo it.";
            case "created" -> "The file was made on the PC.";
            case "beside" -> BESIDE.getOrDefault(ended.said().path("why").asText(""), "The file could not be replaced")
                    + ", so it was left as it is and the new content was put beside it at this path. Tell the person both.";
            case "changed" -> "Nothing was done: the person changed the file meanwhile. For a move or a delete, look for it again first. For a save: read it again with ReadPcFiles, make your change "
                    + "on that copy, and save. Only if they changed the very part you changed, save with beside true.";
            case "stands" -> "Nothing was done: a file of that name stands there already, and it was left as it is. Choose another name, or, to "
                    + "change that file, read it and save to it.";
            case "moved" -> (ended.said().path("why").isTextual() ? "Another file stands where it was, so it was put beside that one. " : "")
                    + "The file is at this path now. undo with this version brings it back.";
            case "deleted" -> "The file is in the PC's recycle bin, not gone for good. " + (ended.said().path("deleted").isTextual()
                    ? "undo with this version brings it back. Tell the person that they can ask for it." : "Only the person can take it back, there.");
            case "restored" -> (ended.said().path("why").isTextual() ? "Another file stands where it was, so it was put beside that one. " : "")
                    + "The file is back from the recycle bin at this path.";
            case "held" -> "Nothing was done: another program has the file open. Ask the person to close it, then try again.";
            case "drive" -> "Nothing was moved: the other place is on another drive, where a file cannot be moved yet. The file stands where it was.";
            case "no-bin" -> "Nothing was deleted: this place has no recycle bin, and a file is never deleted for good here. The person can "
                    + "delete it themselves.";
            case "gone" -> "Nothing came back: the file is no longer in the recycle bin.";
            case "not-saved" -> BESIDE.getOrDefault(ended.said().path("why").asText(""), "The file could not be replaced")
                    + ", and nothing may be put beside it because only that one file is open to this conversation. Nothing was saved. Tell the "
                    + "person; the result is in the workspace.";
            case "opened" -> "The file is open on the person's screen.";
            default -> "The desktop app told an outcome this server does not know. Do not say it was done; look at the file again to see.";
        };
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("did", did);
        for (String field : List.of("path", "version")) {
            if (ended.said().path(field).isTextual()) {
                data.put(field, ended.said().path(field).asText());
            }
        }
        // 되돌릴 때 부를 것 하나 — 옮기기는 그 호출이고, 휴지통은 앱이 말한 것이다.
        if ("moved".equals(did)) {
            data.put("version", ended.callId());
        } else if ("deleted".equals(did) && ended.said().path("deleted").isTextual()) {
            data.put("version", ended.said().path("deleted").asText());
        }
        data.put("notice", notice);
        return ToolResponse.success(data);
    }

    private static String text(Map<String, Object> arguments, String name) {
        return arguments.get(name) instanceof String s ? s.strip() : "";
    }
}
