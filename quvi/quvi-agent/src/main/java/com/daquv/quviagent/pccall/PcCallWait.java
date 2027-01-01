package com.daquv.quviagent.pccall;

import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.settings.PcThing;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** 도구 하나가 PC 의 호출을 만들고 그 끝까지 기다린다 — 턴이나 도구가 놓이면 호출도 거둔다. */
@Slf4j
@RequiredArgsConstructor
final class PcCallWait {

    /** 앱에게는 서버가 없는 호출이다. */
    private static final String PC = "pc";
    private static final long EVERY_MS = 500;
    // 한 걸음마다 기다리는 일이라 더 자주 묻는다 — 앱의 한 걸음은 1초가 되지 않는다.
    private static final long EVERY_STEP_MS = 100;
    static final String OLD_APP = "The desktop app on this person's PC cannot do this - ask them to update the app. PC files are "
            + "read on Windows only. Nothing was done on the PC";
    static final String CANNOT_CHANGE = "The desktop app on this person's PC is too old to save, create, undo or open files - it can only "
            + "read them. Ask them to update the app. Nothing was changed on the PC; the result is in the workspace, where they can download it";

    static final String CANNOT_MOVE = "The desktop app on this person's PC is too old to move or delete files. Ask them to update the app. "
            + "Nothing was changed on the PC";
    static final String CANNOT_LOOK = "The desktop app on this person's PC cannot use its camera: it is too old, or not on Windows. Ask them "
            + "to update the Windows app. No picture was taken";
    static final String CANNOT_RUN = "No desktop app of this person that is linked now runs commands in that shell: a Windows PC has "
            + "powershell, a Mac has bash, and an older app has neither - then ask them to update it. Nothing was run";
    static final String CANNOT_CONTROL = "The desktop app on this person's PC cannot let an agent use the screen, mouse and keyboard - it works "
            + "in the Windows app only, and an older one has to be updated. Nothing was done on the PC";
    private static final String ENDED_HERE = "No desktop app confirmed it. The permissions have ended on the server, so nothing more is taken by "
            + "them; the app on each PC ends its own when it next asks the server";
    // 뒤에 더해진 말 — 할 줄 모르는 앱이면 호출을 만들기 전에 그렇다고 한다.
    private static final Map<String, String> TOO_OLD = Map.of(PcFileTools.CHANGES, CANNOT_CHANGE, PcFileTools.MOVES, CANNOT_MOVE,
            PcFileTools.DELETES, CANNOT_MOVE, PcFileTools.CAMERA, CANNOT_LOOK, PcFileTools.POWERSHELL, CANNOT_RUN, PcFileTools.BASH, CANNOT_RUN,
            PcFileTools.CONTROL, CANNOT_CONTROL);

    private final PcCalls calls;
    private final String person;
    private final String sessionId;
    // 앱이 가져간 뒤에 놓인 호출의 id 를 받는다 — PC 에서 이미 도는 것을 멈추게.
    private final Consumer<String> left;

    PcCallWait(PcCalls calls, String person, String sessionId) {
        this(calls, person, sessionId, id -> { });
    }

    /**
     * 호출의 끝.
     *
     * @param error  끝을 돌려줄 것이 없는 까닭, 도구의 답 그대로. 됐으면 null
     * @param status 호출이 스스로 끝난 상태. 끝나기 전에 놓였거나 만들지 못했으면 null
     */
    record Ended(String callId, JsonNode said, String error, String status) {
    }

    Ended run(WorkflowControl control, String toolCallId, String kind, String capability, ObjectNode args) {
        return run(control, toolCallId, kind, capability, args, (Path) null);
    }

    /** @param at 그 사람의 PC 들 가운데 이 호출을 가져갈 하나가 하는 말 */
    Ended runAt(WorkflowControl control, String toolCallId, String kind, String capability, ObjectNode args, String at) {
        return run(control, toolCallId, kind, capability, args, null, List.of(capability, at));
    }

    /** @param copy PC 에 둘 내용 — {@link PcCalls#copyOf} 의 사본. 없으면 null */
    Ended run(WorkflowControl control, String toolCallId, String kind, String capability, ObjectNode args, Path copy) {
        return run(control, toolCallId, kind, capability, args, copy, List.of(capability));
    }

    private Ended run(WorkflowControl control, String toolCallId, String kind, String capability, ObjectNode args, Path copy,
                      List<String> requires) {
        boolean later = TOO_OLD.containsKey(capability);
        String old = TOO_OLD.getOrDefault(capability, OLD_APP);
        if (later && !calls.appCan(person, capability).orElse(true)) {
            return failed(null, ToolResponse.PRECONDITION_NOT_MET, old);
        }
        String id;
        try {
            ObjectNode judgement = JsonMappers.DEFAULT.createObjectNode().put("verdict", "auto").put("autoBecause",
                    later && !PcFileTools.CAMERA.equals(capability) ? "internal" : "read-only");
            judgement.putArray("reasons");
            PcCalls.NewCall call = new PcCalls.NewCall(sessionId, person, PC, kind, PC, args, true, judgement, requires);
            id = copy == null ? calls.create(call) : calls.createWith(call, copy);
        } catch (PcCalls.Refused e) {
            return failed(null, ToolResponse.PRECONDITION_NOT_MET, e.getMessage());
        }
        if (control != null) {
            control.onToolAbandoned(toolCallId, () -> drop(id));
        }
        try {
            while (true) {
                PcCalls.Own now = calls.collect(id, sessionId).orElse(null);
                if (now == null || control != null && control.isCancelled()) {
                    drop(id);
                    return failed(id, ToolResponse.INTERRUPTED, "The turn was interrupted.");
                }
                if (PcCalls.PENDING.equals(now.status()) && !calls.appCan(person, capability).orElse(true)) {
                    drop(id);
                    return failed(id, ToolResponse.PRECONDITION_NOT_MET, old);
                }
                if (!PcCalls.PENDING.equals(now.status()) && !PcCalls.APPROVED.equals(now.status())) {
                    return ended(now);
                }
                Thread.sleep(PcFileTools.CONTROL.equals(capability) ? EVERY_STEP_MS : EVERY_MS);
            }
        } catch (InterruptedException e) {
            drop(id);
            Thread.currentThread().interrupt();
            return failed(id, ToolResponse.INTERRUPTED, "The turn was interrupted.");
        } finally {
            if (control != null) {
                control.clearAbandonHook(toolCallId);
            }
        }
    }

    /**
     * 이 대화가 쓸 수 있는 이 종류들의 허용을 모든 PC 에서 거둔다.
     *
     * @param shut 앱을 부르지 못하는 까닭 — 부를 수 있으면 null
     */
    String withdraw(WorkflowControl control, String toolCallId, List<PcThing> things, String capability, String shut) {
        // 호출은 먼저 가져간 앱 하나만 답한다 — 서버의 사본을 먼저 끝내야 다른 PC 의 허용도 끝난다.
        Map<PcThing, Integer> here = new EnumMap<>(PcThing.class);
        things.forEach(thing -> here.put(thing, calls.withdrawGrants(person, sessionId, thing)));
        String error = shut == null ? null : ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, shut);
        int ended = 0;
        for (PcThing thing : things) {
            int said = 0;
            if (error == null) {
                Ended done = run(control, toolCallId, PcCalls.PC_USE_WITHDRAW, capability,
                        JsonMappers.DEFAULT.createObjectNode().put("thing", thing.getId()).putNull("name"));
                error = done.error();
                said = error == null ? done.said().path("withdrawn").asInt() : 0;
            }
            // 앱이 끝낸 것은 대개 여기서 끝낸 그것이다 — 더하면 두 번 센다.
            ended += Math.max(here.get(thing), said);
        }
        if (error == null) {
            return ToolResponse.success(Map.of("withdrawn", ended));
        }
        return here.values().stream().allMatch(n -> n == 0) ? error
                : ToolResponse.success(Map.of("withdrawn", ended, "note", ENDED_HERE));
    }

    void dropFile(String id) {
        calls.dropFile(id);
    }

    PcCalls calls() {
        return calls;
    }

    // 거둔 것이나 그사이 끝난 것이나 대화에 따로 알리지 않는다.
    private void drop(String id) {
        try {
            if (calls.cancel(id, PC, sessionId)) {
                left.accept(id);
            }
            calls.collect(id, sessionId);
            calls.dropFile(id);
        } catch (RuntimeException e) {
            log.warn("[pc-call] a call nobody waits for could not be taken back id={}: {}", id, e.toString());
        }
    }

    private static Ended ended(PcCalls.Own call) {
        JsonNode result = call.result() == null ? JsonMappers.DEFAULT.createObjectNode() : call.result();
        return switch (call.status()) {
            case PcCalls.DONE -> said(call.id(), result.path("stdout").asText(""));
            case PcCalls.REJECTED -> failed(call.id(), call.status(), ToolResponse.PRECONDITION_NOT_MET, "The person or their desktop app refused: "
                    + call.refusal() + " - nothing was done. Tell the person, and do not try another way to the same place");
            case PcCalls.EXPIRED -> failed(call.id(), call.status(), ToolResponse.PRECONDITION_NOT_MET, "Nobody answered on the person's PC within "
                    + PcCalls.WAIT.toMinutes() + " minutes, so nothing was done");
            default -> result.path("noResult").asBoolean(false)
                    ? failed(call.id(), null, ToolResponse.RESULT_UNKNOWN, "The PC took the request and never told how it ended")
                    : failed(call.id(), call.status(), ToolResponse.FILE_READ_ERROR, "The PC could not do it: " + result.path("error").asText("no reason given"));
        };
    }

    private static Ended said(String id, String stdout) {
        try {
            JsonNode said = JsonMappers.DEFAULT.readTree(stdout);
            if (said != null && said.isObject()) {
                return new Ended(id, said, null, PcCalls.DONE);
            }
        } catch (JsonProcessingException e) {
            log.warn("[pc-call] an answer that is not JSON id={}", id);
        }
        return failed(id, ToolResponse.INTERNAL_ERROR, "The desktop app's answer could not be read");
    }

    private static Ended failed(String id, String code, String message) {
        return failed(id, null, code, message);
    }

    private static Ended failed(String id, String status, String code, String message) {
        return new Ended(id, null, ToolResponse.error(code, message), status);
    }
}
