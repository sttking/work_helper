package com.daquv.quviagent.session;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.daquv.quviagent.adapter.BackgroundTask;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.areas.AreaSupport;
import com.daquv.quviagent.contract.SandboxProfilesApi;
import com.daquv.quviagent.relay.CardValue;
import com.daquv.quviagent.relay.ConfirmCard;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.sandbox.SandboxProfiles;
import com.daquv.quviagent.store.SessionStore.SessionInfo;
import com.daquv.quviagent.words.Words;

/**
 * 화면의 대화 메뉴가 하는 일(SBS-I13) — 이름, 고정, 중지, 백그라운드 작업 멈추기, 기다리는 말 거두기, 돌리는 것, 샌드박스 프로필, 올린 파일 빼기. 카드에 보일 것과 눌린 뒤에 할 일을
 * 짓기만 한다. 권한은 화면과 같은 {@link SessionService} 가 지킨다.
 */
final class SessionChanges {

    static final String RENAME = "rename";
    static final String PIN = "pin";
    static final String UNPIN = "unpin";
    static final String STOP = "stop";
    static final String STOP_BACKGROUND = "stop_background";
    static final String WITHDRAW = "withdraw";
    static final String SEND_NOW = "send_now";
    static final String MOVE = "change_orchestrator";
    static final String SANDBOX = "change_sandbox";
    static final String REMOVE_FILE = "remove_file";
    static final List<String> OPERATIONS = List.of(RENAME, PIN, UNPIN, STOP, STOP_BACKGROUND, WITHDRAW, SEND_NOW, MOVE, SANDBOX,
            REMOVE_FILE);

    private final SessionService sessions;
    private final SandboxProfiles sandboxes;

    SessionChanges(SessionService sessions, SandboxProfiles sandboxes) {
        this.sessions = sessions;
        this.sandboxes = sandboxes;
    }

    /** @param write 눌린 뒤에 한다. 결과는 모델이 읽는다 */
    record Plan(List<String> lines, List<ConfirmCard.Change> changes, List<Entry.Confirmation.Section> sections,
                Supplier<Map<String, Object>> write) {

        Plan(String lead, Supplier<Map<String, Object>> write) {
            this(List.of(lead), List.of(), List.of(), write);
        }

        Plan(String lead, ConfirmCard.Change change, Supplier<Map<String, Object>> write) {
            this(List.of(lead), List.of(change), List.of(), write);
        }

        Plan(List<String> lines, Entry.Confirmation.Section section, Supplier<Map<String, Object>> write) {
            this(lines, List.of(), List.of(section), write);
        }
    }

    Plan plan(String defaultChat, String person, SubSessionMessages words, String operation,
              Map<String, Object> arguments) {
        String given = EditSessionsTool.optional(arguments, "sessionId", 255);
        String id = given == null ? defaultChat : given;
        SessionInfo there = sessions.find(id, person).filter(s -> !s.room())
                .orElseThrow(() -> SubSessions.notFound(id));
        String name = words.name(there.title());
        return switch (operation) {
            case RENAME -> {
                String title = EditSessionsTool.required(arguments, "title", SubSessions.TITLE_MAX);
                yield new Plan(words.renameLine(name, title), AreaSupport.change("title", there.title(), title), () -> {
                    sessions.rename(id, person, title);
                    return Map.of("sessionId", id, "title", title);
                });
            }
            case PIN, UNPIN -> {
                boolean pinned = PIN.equals(operation);
                yield new Plan(words.pinLine(name, pinned),
                        () -> Map.of("sessionId", id, "pinned", sessions.pin(id, person, pinned)));
            }
            case STOP -> {
                if (id.equals(defaultChat)) {
                    throw EditSessionsTool.invalid("That is this conversation. The person stops it on their screen.");
                }
                if (!sessions.turnRunningAnywhere(id)) {
                    throw unmet("Nothing is running in session '" + id + "'.");
                }
                yield new Plan(words.stopLine(name), () -> {
                    sessions.interrupt(id, person);
                    return Map.of("sessionId", id, "stopping", true);
                });
            }
            case STOP_BACKGROUND -> {
                List<String> wanted = EditSessionsTool.strings(arguments, "taskIds");
                List<BackgroundTask> running = runningIn(id, person);
                List<BackgroundTask> chosen = running.stream()
                        .filter(t -> wanted.isEmpty() || wanted.contains(t.id())).toList();
                if (chosen.isEmpty() || !chosen.stream().map(BackgroundTask::id).toList().containsAll(wanted)) {
                    throw unmet((wanted.isEmpty() ? "No background task" : "Not every one of those tasks") + " that can be "
                            + "stopped runs in session '" + id + "'." + (running.isEmpty() ? "" : " Running: " + String.join(
                                    " | ", running.stream().map(t -> t.id() + " " + titleOf(t)).toList())));
                }
                yield new Plan(List.of(words.stopBackgroundLine(name)), new Entry.Confirmation.Section(
                        Words.say("card.section.tasks"), chosen.stream().map(SessionChanges::titleOf).toList(), null),
                                () -> {
                    SessionService.StoppedWork done = sessions.stopBackground(id, person,
                            chosen.stream().map(BackgroundTask::id).toList());
                    return Map.of("sessionId", id, "stopped", done.stopped(), "notRunning", done.notRunning(), "failed",
                            done.failed());
                });
            }
            case WITHDRAW -> {
                String text = EditSessionsTool.required(arguments, "text", SubSessions.SAID_MAX);
                SessionService.WaitingWords waiting = sessions.waitingWords(id, person);
                String said = waiting.texts().stream().filter(w -> w.strip().equals(text)).reduce((a, b) -> b)
                        .orElseThrow(() -> unmet("No such words of the person wait in session '" + id + "'."
                                + (waiting.texts().isEmpty() ? "" : " Waiting: " + String.join(" | ", waiting.texts()))));
                if (!waiting.withdrawable()) {
                    throw unmet("What runs session '" + id + "' cannot give back words sent to it.");
                }
                yield new Plan(List.of(words.withdrawLine(name)),
                        new Entry.Confirmation.Section(Words.say("card.section.words"), null, said),
                        () -> Map.of("sessionId", id, "withdrawn", sessions.withdraw(id, person, said)));
            }
            case SEND_NOW -> {
                if (id.equals(defaultChat)) {
                    throw EditSessionsTool.invalid("That is this conversation. The person sends them on their screen.");
                }
                List<String> waiting = sessions.waitingWords(id, person).texts();
                if (waiting.isEmpty()) {
                    throw unmet("No words of the person wait in session '" + id + "'.");
                }
                yield new Plan(words.sendNowLines(name),
                        new Entry.Confirmation.Section(Words.say("card.section.waiting"), waiting, null),
                        () -> Map.of("sessionId", id, "sent", sessions.sendNow(id, person)));
            }
            case MOVE -> {
                String orchestrator = EditSessionsTool.required(arguments, "orchestrator", 16);
                mustOwn(there, person);
                if (sessions.turnRunning(id)) {
                    throw unmet("Session '" + id + "' is running; what runs it changes only between turns"
                            + (id.equals(defaultChat) ? ", so for this conversation the person does it on their screen."
                            : "."));
                }
                yield new Plan(words.orchestratorLine(name),
                        AreaSupport.change("sessionOrchestrator", CardValue.code("orchestrator", sessions.orchestrator(id)),
                                CardValue.code("orchestrator", orchestrator)), () -> {
                    sessions.chooseOrchestrator(id, person, orchestrator);
                    return Map.of("sessionId", id, "orchestrator", orchestrator);
                });
            }
            case SANDBOX -> {
                String profile = EditSessionsTool.required(arguments, "profile", 63);
                String wanted = "default".equals(profile) ? "" : profile;
                mustOwn(there, person);
                if (sessions.executor().tier() != SandboxTier.TIER_1) {
                    throw unmet("This deployment runs no sandbox container.");
                }
                SandboxProfilesApi.Offered known = sandboxes.offered(id);
                List<String> offered = known.profiles().stream().map(o -> o.name()).toList();
                if (!wanted.isEmpty() && !offered.contains(wanted)) {
                    throw EditSessionsTool.invalid("No sandbox profile named '" + wanted + "'. Choose 'default'"
                            + (offered.isEmpty() ? "." : " or one of: " + String.join(", ", offered) + "."));
                }
                yield new Plan(words.sandboxLine(name, wanted), AreaSupport.change("sandboxProfile",
                        profileValue(known.chosen()), profileValue(wanted)), () -> {
                    sandboxes.choose(id, wanted);
                    return Map.of("sessionId", id, "profile", profile);
                });
            }
            case REMOVE_FILE -> {
                String file = EditSessionsTool.required(arguments, "file", 255);
                try {
                    var uploads = sessions.attachmentNames(id, person);
                    if (!uploads.contains(file)) {
                        throw EditSessionsTool.invalid("No uploaded file named '" + file + "' in session '" + id + "'."
                                + (uploads.isEmpty() ? "" : " Uploaded: " + String.join(", ", uploads) + "."));
                    }
                } catch (IOException e) {
                    throw unmet("The files of session '" + id + "' could not be read.");
                }
                yield new Plan(words.removeFileLine(name, file), () -> {
                    try {
                        sessions.removeUpload(id, person, file);
                    } catch (IOException e) {
                        throw unmet("The file could not be removed.");
                    }
                    return Map.of("sessionId", id, "removed", file);
                });
            }
            default -> throw EditSessionsTool.invalid("Unknown operation.");
        };
    }

    private static Object profileValue(String name) {
        return name == null || name.isEmpty() ? CardValue.word("defaultProfile") : name;
    }

    private static String titleOf(BackgroundTask task) {
        return task.title() == null ? task.kind() : task.title();
    }

    private List<BackgroundTask> runningIn(String id, String person) {
        try {
            return sessions.backgroundTasks(id, person).tasks();
        } catch (SessionService.Rejected e) {
            throw unmet("What runs in the background of session '" + id + "' could not be read: " + e.getMessage() + ".");
        }
    }

    private static void mustOwn(SessionInfo there, String person) {
        if (!person.equals(there.ownerId())) {
            throw new SubSessions.Refused(ToolResponse.NOT_AUTHORIZED, "Only the person who made the session does this.");
        }
    }

    private static SubSessions.Refused unmet(String message) {
        return new SubSessions.Refused(ToolResponse.PRECONDITION_NOT_MET, message);
    }
}
