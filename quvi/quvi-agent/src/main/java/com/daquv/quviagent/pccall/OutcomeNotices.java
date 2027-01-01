package com.daquv.quviagent.pccall;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import com.daquv.quviagent.relay.OpenableAddresses;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * quring 자신의 호출의 결과를 대화에 알리는 글(RD-I12) — 샌드박스의 명령이 찍었을 것을 앱의 알림으로 말한다. 글은 에이전트에게 하는 말이다: 무엇이
 * 됐는지와 다음에 할 일을 말한다. 가져온 파일은 싣지 않는다(대화 밖에 둔다).
 */
final class OutcomeNotices {

    static String refusalAlsoTold() {
        return Words.say("call.refusalAlsoTold");
    }

    static String uncollected() {
        return Words.say("call.uncollected");
    }

    static String stopped() {
        return Words.say("call.stopped");
    }

    private OutcomeNotices() {
    }

    /** 알림 한 통 — 앱의 표시, 어느 호출인지, 그리고 할 말. */
    static String notice(QuringPcCall c, JsonNode args, String what) {
        String place = PcCalls.ON_THE_PC.contains(c.getCallKind()) ? ""
                : (fleet(c) ? Words.say("call.box") : Words.say("call.domain")) + c.getTarget();
        return Words.say("call.head", "mark", OpenableAddresses.appNotice(), "tool", c.getCallKind(), "place", place, "args", shownArgs(args), "what", what);
    }

    /** 사람의 거절, 또는 사람을 대신한 앱의 거절. 묻지 않고 실행하는 호출을 거절한 것은 앱이다. */
    static String refusal(QuringPcCall c, String reason, boolean byApp) {
        if (byApp || c.isRunUnasked()) {
            return Words.say("call.appRefused", "reason", (reason == null ? "" : Words.say("call.reason", "reason", reason)));
        }
        return Words.say("call.personRefused", "reason", (reason == null ? "" : Words.say("call.personsReason", "reason", reason)));
    }

    /** 거절된 그때의 알림. */
    static String refusedNow(QuringPcCall c, String reason, boolean byApp) {
        return (byTool(c) ? "" : refusalAlsoTold() + "\n") + refusal(c, reason, byApp);
    }

    /** 아무도 거두지 않은 결과. */
    static String uncollected(QuringPcCall c, JsonNode args, JsonNode result, String refusal) {
        String what = switch (c.getStatus()) {
            case PcCalls.REJECTED -> refusal(c, refusal, true);
            // 승인된 뒤 결과가 오지 않아 실패로 닫은 것은 실행됐는지 모른다 — 앱이 알린 실패와 다르다.
            case PcCalls.DONE, PcCalls.FAILED -> result != null && result.path("noResult").asBoolean(false) ? unanswered(c)
                    : result(c, args, result == null ? JsonMappers.DEFAULT.createObjectNode() : result);
            default -> expired(c);
        };
        return (byTool(c) ? "" : uncollected() + "\n") + what;
    }

    private static String expired(QuringPcCall c) {
        return fleet(c)
                ? Words.say("call.expiredUntaken")
                : Words.say("call.expiredUnapproved");
    }

    private static String unanswered(QuringPcCall c) {
        return Words.say("call.unanswered", "told", ((fleet(c) || files(c)) && c.isRunUnasked() ? Words.say("call.takenUnanswered", "device", device(c)) : Words.say("call.approvedUnanswered", "device", device(c))));
    }

    private static String result(QuringPcCall c, JsonNode args, JsonNode r) {
        boolean ok = r.path("ok").asBoolean(false);
        List<String> lines = new ArrayList<>();
        lines.add(ranBy(c));
        lines.add(Words.say("call.result", "outcome", (ok ? Words.say("call.succeeded") : Words.say("call.failed")), "exit", (r.path("exitCode").isInt() ? " (exit " + r.get("exitCode").asInt() + ")" : "")));
        if (r.hasNonNull("error")) {
            lines.add(Words.say("call.appError", "error", r.get("error").asText()));
        }
        String output = PcCalls.SECRET_REQUEST.equals(c.getCallKind()) ? (ok ? secretLine(args, r) : "")
                : outputOf(r.path("stdout").asText(""), r.path("stderr").asText(""));
        lines.add(output.isEmpty() ? Words.say("call.noOutput") : output);
        int cut = r.path("cut").asInt(0);
        if (cut > 0) {
            lines.add(Words.say("call.outputCut", "bytes", cut));
        }
        if (r.path("bytes").isNumber()) {
            lines.add(Words.say("call.pulledNotPut", "bytes", r.get("bytes").asLong()));
        }
        if (files(c)) {
            if (ok && (PcCalls.PC_FILE_READ.equals(c.getCallKind()) || PcCalls.PC_SHELL_FETCH.equals(c.getCallKind()))) {
                lines.add(Words.say("call.fileNotPut"));
            }
            lines.add(Words.say("call.nameIsData"));
        }
        lines.add(Words.say("call.tellShortly"));
        return String.join("\n", lines);
    }

    private static String ranBy(QuringPcCall c) {
        if (fleet(c)) {
            return c.isRunUnasked()
                    ? Words.say("call.ranUnasked", "device", device(c), "target", c.getTarget())
                    : Words.say("call.ranApproved", "device", device(c), "target", c.getTarget());
        }
        if (files(c)) {
            return Words.say("call.appDid", "device", device(c));
        }
        return c.isRunUnasked()
                ? Words.say("call.didUnasked", "device", device(c))
                : Words.say("call.didApproved", "device", device(c));
    }

    // 값은 이 서버에 없다 — 칸·길이·앞부분 확인과 쓰는 법만.
    private static String secretLine(JsonNode args, JsonNode r) {
        String name = args == null ? "" : args.path("name").asText("");
        String prefix = args != null && args.path("startsWith").isTextual() ? args.get("startsWith").asText() : null;
        String check = prefix == null || !r.path("startsWithOk").isBoolean() ? ""
                : r.get("startsWithOk").asBoolean() ? Words.say("call.startsWith", "prefix", prefix)
                : Words.say("call.startsNotWith", "prefix", prefix);
        return Words.say("call.secretGiven", "name", name, "length", (r.path("length").isInt() ? Words.say("remote.secretLength", "length", r.get("length").asInt()) : ""), "check", check);
    }

    private static String outputOf(String stdout, String stderr) {
        if (stderr.isEmpty()) {
            return stdout;
        }
        if (stdout.isEmpty()) {
            return "--- stderr ---\n" + stderr;
        }
        return "--- stdout ---\n" + stdout + "\n--- stderr ---\n" + stderr;
    }

    // 파일의 바이트는 대화에 싣지 않는다 — 크기만.
    private static String shownArgs(JsonNode args) {
        if (args == null || !args.isObject()) {
            return "{}";
        }
        ObjectNode shown = ((ObjectNode) args).deepCopy();
        for (String field : List.of("content", "contentBase64")) {
            if (shown.path(field).isTextual()) {
                shown.put(field, "<" + shown.get(field).asText().getBytes(StandardCharsets.UTF_8).length + " bytes>");
            }
        }
        // 배포가 막은 자리와 대화를 보는 사람은 PC 에게만 하는 말이다(PCF-I17).
        if (shown.path("policy").isObject()) {
            shown.remove(List.of("about", "policy", "windows"));
        }
        return shown.toString();
    }

    // 샌드박스의 명령이 아니라 도구가 만든 호출 — PC 의 점검은 결과가 언제나 이 알림으로만 온다.
    private static boolean byTool(QuringPcCall c) {
        return PcCalls.PC_HOLD_CHECK.equals(c.getCallKind()) || files(c);
    }

    private static boolean files(QuringPcCall c) {
        return PcCalls.PC_FILES.contains(c.getCallKind());
    }

    private static boolean fleet(QuringPcCall c) {
        return "fleet".equals(c.getServerName());
    }

    private static String device(QuringPcCall c) {
        return c.getDevice() == null ? "" : c.getDevice();
    }
}
