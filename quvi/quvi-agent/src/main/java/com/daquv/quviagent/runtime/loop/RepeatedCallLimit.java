package com.daquv.quviagent.runtime.loop;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.support.Hashes;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.extern.slf4j.Slf4j;

/**
 * agent loop 의 같은 호출 반복 상한 — 같은 tool 을 같은 인자로 불러 같은 결과를 받는 일이 되풀이되면 그 호출을 막고, 막힌
 * 호출을 또 부르면 loop 를 멈춘다.
 *
 * <p>호출의 열쇠는 (tool, 인자) 이고 결과가 같을 때만 센다 — 인자가 다르면 다른 일이고, 같은 인자에 결과가 바뀌면 진전이라
 * 1 부터 다시 센다. 인자가 결과를 정하지 않는 호출(펼치지 않은 tool·읽지 못한 인자·필수 인자가 빠진 호출)은 인자를 빼고
 * (tool, 오류) 가 열쇠다. 열쇠마다 따로 세므로 사이에 다른 호출이 끼어도 이어 센다(A/B 를 번갈아 되풀이하는 것도 잡힌다).
 * 한 LLM 응답 안의 같은 호출은 한 번만 센다 — 모델이 그 결과를 아직 못 봤다.
 *
 * <p>상한 N: 같은 결과가 N−1 번째인 호출(2 이상일 때만)의 tool 결과에 경고를 잇고, 그 열쇠의 다음 호출은 실행하지 않고
 * 거절해 모델에게 한 번 더 기회를 준다. 거절된 열쇠를 또 부르면 멈춘다. 막힘은 이 loop 진입이 끝날 때까지 간다.
 *
 * <p>무진전 경고(선택): 같은 tool 을 인자와 상관없이 <b>잇달아</b> 불러 같은 결과(오류는 따옴표로 묶인 값·숫자를 가린 꼴)를 K 번
 * 받으면 그 호출의 tool 결과에 경고만 잇는다 — 막지도 멈추지도 않는다. 인자를 조금씩 바꾸며 헛도는 loop 는 위 열쇠가 매번
 * 달라 잡히지 않는데, 사이에 다른 tool 이 끼거나 결과가 바뀌면 진전이라 다시 센다.
 *
 * <p>계약: 한 loop 진입이 회차마다 한 번, 회차의 tool 결과가 다 붙은 뒤 다음 LLM 호출 전에 {@link #observe} 를 부른다 —
 * 한 번에 새로 쌓인 호출이 한 LLM 응답의 것이다. thread 안전하지 않다. quvi-data 의 같은 이름 class 를 옮긴 것이다 — 규칙을 고치면
 * 두 곳을 함께 고친다.
 */
@Slf4j
public final class RepeatedCallLimit {

    /** quvi-data 의 기본 상한 N — node override 가 비었을 때의 값. */
    public static final int DEFAULT_CAP = 3;

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;

    // 같은 결과가 호출마다 달리 찍는 값(id·시각·서명 token) — 그대로 두면 같은 결과가 매번 새 결과로 읽혀 상한이 걸리지 않는다.
    // 숫자는 가리지 않는다: 건수·합계가 바뀐 결과는 진전이고, 가리면 진전이 반복으로 읽힌다.
    // resultIndex 는 예외다 — 여러 page 인 결과의 응답에 그 시도의 번호로 붙어 같은 SQL 을 다시 보내면 매번 커진다.
    private static final Pattern UUID_LIKE = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern TIMESTAMP = Pattern.compile(
            "\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}(?::\\d{2}(?:\\.\\d+)?)?(?:Z|[+-]\\d{2}:?\\d{2})?");
    private static final Pattern OPAQUE_TOKEN = Pattern.compile(
            "(?<![A-Za-z0-9_-])(?=[A-Za-z0-9_-]*\\d)(?=[A-Za-z0-9_-]*[A-Za-z])[A-Za-z0-9_-]{32,}(?![A-Za-z0-9_-])");
    // 무진전 비교에서 오류 문구의 값을 가린다 — "column 'a' not found" 와 "column 'b' not found" 는 같은 꼴의 오류다.
    private static final Pattern QUOTED_VALUE = Pattern.compile("'[^']*'|\"[^\"]*\"|`[^`]*`");
    private static final Pattern RESULT_INDEX = Pattern.compile("(\\\\?\"resultIndex\\\\?\"\\s*:\\s*)\\d+");
    private static final Pattern NUMBER = Pattern.compile("\\d+");
    private static final Pattern BLANKS = Pattern.compile("(?:\\s|\\\\[nrt])+");
    // 봉투 안 봉투를 몇 겹까지 벗기나 — 표면을 한 번 거치면 한 겹이다.
    private static final int MAX_UNWRAP = 3;

    // 문구는 모델이 읽는다. 머리는 심각도(WARN·ERROR)로 열어 참고로 넘기지 못하게 하고, 무엇을 할지를 금지보다 앞에 둔다.
    // 오류 본문을 인용하는 건 원인을 아는 쪽이 tool 의 handler 라서다 — 이 상한은 어느 인자가 문제인지 모르고, 인자 이름만 안다.
    private static final String FIX_ERROR = "Change what the error names in the arguments. If you cannot, stop calling "
            + "tools and tell the user what you tried and why it failed.";
    private static final String FIX_NOT_RUN = "Change what the error names. If you cannot, stop calling tools and tell "
            + "the user what you tried and why it failed.";
    private static final String FIX_RESULT = "You already have this result: use it to answer, or change the arguments.";
    private static final String WARNING_TAIL = "One more identical call is refused, and repeating it after that ends "
            + "this turn with no answer for the user.";
    private static final String WARNING_TAIL_NOT_RUN = "One more like it is refused, and repeating it after that ends "
            + "this turn with no answer for the user.";
    // 상한에서 마지막 답을 받는 loop 는 답 없이 끝나지 않는다 — 위 문구는 그 loop 에서 거짓이다.
    private static final String WARNING_TAIL_FINAL = "One more identical call is refused, and repeating it after that "
            + "takes your tools away: you will have to answer with what you have.";
    private static final String WARNING_TAIL_FINAL_NOT_RUN = "One more like it is refused, and repeating it after that "
            + "takes your tools away: you will have to answer with what you have.";
    private static final int QUOTE_MAX = 200;

    // 마지막 답을 강제하는 호출 앞에 user 메시지로 실린다. tool 을 못 쓰는 호출이라 무엇을 하라는 말만 한다.
    public static final String LIMIT_NOTE = "You have reached the limit on tool calls for this turn. Do not call any "
            + "more tools. Answer the user now with what you already have, and say plainly what you could not find "
            + "or finish.";

    // 열쇠의 갈래 — 인자가 결과를 정하는 호출은 인자로, 아닌 호출은 오류로 가른다.
    private static final String BY_ARGUMENTS = "#";
    private static final String BY_ERROR = "!";

    private final int cap;
    private final int blockAt;
    private final LoopGuard guard;
    private final Map<String, Integer> callsPerTool = new HashMap<>();
    private final Map<String, Count> counts = new HashMap<>();
    private final Set<String> blocked = new HashSet<>();
    private final Set<String> refusedOnce = new HashSet<>();
    private int consumedHistory;
    private int consumedUnexecuted;
    private String finalAnswerNote;
    private String stallTool;
    private String stallOutcome;
    private int stallRun;

    /**
     * 이 진입이 시작될 때까지 쌓인 호출은 세지 않는다 — 세면 새 입력으로 다시 들어온 turn 이 첫 시도에서 곧바로 막힌다.
     */
    public RepeatedCallLimit(int cap, LoopGuard guard, LoopEntry entry) {
        this.cap = cap;
        this.guard = guard;
        // 상한 1 은 2 와 같다 — 첫 호출은 되풀이한 것이 없다.
        this.blockAt = Math.max(cap - 1, 1);
        this.consumedHistory = entry.toolHistory().size();
        this.consumedUnexecuted = entry.unexecutedToolCalls().size();
    }

    public LoopGuard guard() {
        return guard;
    }

    /** 실행된 호출의 열쇠 — tool 과 인자(키 순서를 가린 JSON). 읽지 못하면 {@code null}(세지 않는다). */
    public static String keyOfCall(String toolCallJson) {
        try {
            JsonNode call = MAPPER.readTree(toolCallJson);
            if (!call.path("tool").isTextual()) {
                return null;
            }
            Object arguments = MAPPER.convertValue(call.path("arguments"), Object.class);
            return call.get("tool").asText() + BY_ARGUMENTS + Hashes.sha256Hex(JsonMappers.SORTED.writeValueAsString(arguments));
        } catch (Exception e) {
            return null;
        }
    }

    /** 실행되지 않은 호출의 열쇠 — tool 과 오류. 인자는 들지 않는다. */
    public static String keyOfUnexecuted(String tool, String response) {
        return tool == null ? null : tool + BY_ERROR + Hashes.sha256Hex(normalize(response));
    }

    /** 막힌 열쇠면 실행 대신 돌려줄 거절 응답, 아니면 {@code null}. */
    public String refusal(String tool, String key) {
        if (key == null || !blocked.contains(key)) {
            return null;
        }
        Count count = counts.get(key);
        int times = count != null ? count.times() : blockAt;
        String error = count != null ? count.error() : null;
        String message;
        if (key.startsWith(tool + BY_ERROR)) {
            message = notRunRefusal(tool, times, error);
        } else if (error != null) {
            message = "ERROR: not run. " + tool + " with these arguments" + names(count.arguments()) + " returned the "
                    + "same error " + times + " times" + quote(error) + ". Change the arguments, or answer the user "
                    + "now with what you tried and why it failed. Calling this again ends this turn.";
        } else {
            message = "ERROR: not run. " + tool + " with these arguments" + names(count != null ? count.arguments() : null)
                    + " returned the same result " + times + " times. Use the result you already have, or change the "
                    + "arguments. Calling this again ends this turn.";
        }
        return ToolResponse.error(ToolResponse.REPEATED_CALL, message);
    }

    /**
     * 지난 회차 뒤에 쌓인 호출을 마저 센다. 거절된 열쇠를 또 불렀으면 멈출 까닭을 돌려주고, 아니면 경고할 호출의 tool 결과에
     * 경고를 잇는다.
     */
    public Optional<Trip> observe(LoopEntry state) {
        List<LoopEntry.ToolHistoryEntry> history = state.toolHistory();
        List<LoopEntry.UnexecutedToolCall> unexecuted = state.unexecutedToolCalls();
        int h = Math.min(consumedHistory, history.size());
        int u = Math.min(consumedUnexecuted, unexecuted.size());
        Set<String> inThisResponse = new HashSet<>();
        List<Warning> warnings = new ArrayList<>();
        Trip trip = null;
        finalAnswerNote = null;
        int seen = 0;
        while (h < history.size() || u < unexecuted.size()) {
            int ordinal = seen++;
            // 실행되지 않은 호출은 그때의 이력 길이를 들고 있다 — 그 자리의 실행된 호출보다 앞선다.
            if (u < unexecuted.size() && (h >= history.size() || unexecuted.get(u).afterToolHistorySize() <= h)) {
                LoopEntry.UnexecutedToolCall call = unexecuted.get(u++);
                if (call.refusedKey() != null) {
                    if (inThisResponse.add("refused" + call.refusedKey()) && !refusedOnce.add(call.refusedKey())) {
                        trip = new Trip(call.tool(), cap);
                    }
                    continue;
                }
                if (call.toolCall() != null) {
                    // handler 가 그 인자로 돌고 정책이 거절했다 — 인자가 결과를 정하니 실행된 호출처럼 센다.
                    trip = count(keyOfCall(call.toolCall()), call.tool(), call.response(),
                            argumentNames(call.toolCall()), false, ordinal, inThisResponse, warnings, trip);
                    continue;
                }
                String key = keyOfUnexecuted(call.tool(), call.response());
                trip = count(key, call.tool(), call.response(), null, true, ordinal, inThisResponse, warnings, trip);
            } else {
                LoopEntry.ToolHistoryEntry entry = history.get(h++);
                String key = entry != null ? keyOfCall(entry.toolCall()) : null;
                String tool = key != null ? key.substring(0, key.lastIndexOf(BY_ARGUMENTS)) : null;
                String response = entry != null ? entry.toolResponse() : null;
                boolean missingArgument = key != null && isMissingArgument(response);
                if (missingArgument) {
                    key = keyOfUnexecuted(tool, response);
                }
                trip = count(key, tool, response, entry != null ? argumentNames(entry.toolCall()) : null, missingArgument,
                        ordinal, inThisResponse, warnings, trip);
                if (key != null) {
                    noteStall(tool, response, ordinal, warnings);
                }
            }
        }
        consumedHistory = history.size();
        consumedUnexecuted = unexecuted.size();
        // 상한에 닿았어도 끝내기 전에 tool 없는 답을 한 번 받는다 — 이미 한 번 강제했으면 그대로 끝낸다. finalOnLimit 이 꺼져
        // 있으면 상한이 이긴다: 같은 회차의 다른 강제(무진전)가 상한을 덮어 한 번 더 부르게 두지 않는다.
        if (trip != null) {
            finalAnswerNote = !guard.finalOnLimit() ? null : finalAnswerNote != null ? finalAnswerNote : LIMIT_NOTE;
        }
        if (finalAnswerNote != null && state.requestFinalAnswer(finalAnswerNote)) {
            log.info("마지막 답 강제 - tool 없이 답하게 한다");
            return Optional.empty();
        }
        if (trip == null && !warnings.isEmpty()) {
            warnInLatestRound(state.conversation(), seen, warnings);
        }
        return Optional.ofNullable(trip);
    }

    private Trip count(String key, String tool, String response, String arguments, boolean notRun, int ordinal,
                       Set<String> inThisResponse, List<Warning> warnings, Trip trip) {
        if (key == null) {
            return trip;
        }
        String outcome = Hashes.sha256Hex(normalize(response));
        if (!inThisResponse.add(key + outcome)) {
            return trip;
        }
        Count prev = counts.get(key);
        int times = prev != null && prev.outcome().equals(outcome) ? prev.times() + 1 : 1;
        String error = errorOf(response);
        counts.put(key, new Count(outcome, times, arguments, error));
        if (cap - 1 >= 2 && times == cap - 1) {
            warnings.add(new Warning(ordinal, tool, warning(tool, times, arguments, error, notRun)));
        }
        if (times >= blockAt) {
            blocked.add(key);
        }
        if (times > blockAt && trip == null) {
            // 필수 인자가 빠진 호출은 handler 에 닿아야 오류를 안다 — 미리 거절할 수 없지만 아무것도 하지 않고 돌아왔으니,
            // 그 결과를 거절로 삼아 다른 열쇠와 같이 한 번 더 기회를 준다.
            if (notRun && refusedOnce.add(key)) {
                warnings.add(new Warning(ordinal, tool, notRunRefusal(tool, times, error)));
                return trip;
            }
            // 막힌 열쇠가 실행됐다 — 거절을 거치지 않은 길이다. 상한을 넘겨 돌게 두지 않는다.
            return new Trip(tool, cap);
        }
        return trip;
    }

    /**
     * 같은 tool 의 잇단 호출이 같은 꼴의 결과를 돌려주는 길이를 센다. 다른 tool 이 끼거나 결과의 꼴이 달라지면 처음부터 센다.
     * 길이가 K 의 배수에 닿을 때마다 그 호출에 경고를 잇는다. 같은 호출 반복의 경고가 이미 있는 호출에는 더하지 않는다.
     */
    private void noteStall(String tool, String response, int ordinal, List<Warning> warnings) {
        boolean countCalls = guard.sameToolWarnAfter() > 0;
        boolean countRun = guard.noProgressWarnAfter() > 0;
        int calls = countCalls ? callsPerTool.merge(tool, 1, Integer::sum) : 0;
        if (countRun) {
            String shape = shapeOf(response);
            if (tool.equals(stallTool) && shape.equals(stallOutcome)) {
                stallRun++;
            } else {
                stallTool = tool;
                stallOutcome = shape;
                stallRun = 1;
            }
        }
        boolean fresh = warnings.stream().noneMatch(w -> w.ordinal() == ordinal);
        if (guard.sameToolWarnAfter() > 0 && calls % guard.sameToolWarnAfter() == 0 && fresh) {
            warnings.add(new Warning(ordinal, tool, sameToolWarning(tool, calls)));
            fresh = false;
        }
        if (guard.noProgressWarnAfter() > 0 && stallRun % guard.noProgressWarnAfter() == 0 && fresh) {
            warnings.add(new Warning(ordinal, tool, stallWarning(tool, stallRun, errorOf(response))));
        }
    }

    private static String sameToolWarning(String tool, int calls) {
        return "WARN: you have called " + tool + " " + calls + " times in this turn, and more calls of the same kind "
                + "may not add anything.\nIf you already have what you need, answer the user now. If what you are "
                + "looking for has not turned up, it most likely does not exist: tell the user it was not found "
                + "instead of searching again.";
    }

    private static String stallWarning(String tool, int run, String error) {
        String got = error == null ? "the same result" : "the same kind of error" + quote(error);
        return "WARN: your last " + run + " calls to " + tool + " each got " + got + ", whatever arguments you "
                + "changed. Changing the arguments is not working.\nStop varying this call: read the context you "
                + "have again (schema, earlier results), try a different tool or approach, or stop calling tools "
                + "and tell the user what you tried and why it failed. If what you are looking for does not exist, "
                + "saying so is the correct answer.";
    }

    /**
     * 오류면 code 와 값을 가린 message, 성공이면 id·시각을 가린 응답 전체 — 같은 꼴이면 진전이 없는 것으로 본다. 가리는 것은
     * message 안의 값뿐이다: 봉투째 가리면 JSON 키·code·message 가 모두 따옴표 값이라 오류가 다 한 꼴이 된다.
     */
    private static String shapeOf(String response) {
        if (ToolResponse.isError(response)) {
            try {
                JsonNode error = MAPPER.readTree(response).path("error");
                if (error.path("code").isTextual()) {
                    // 데이터 표면 도구의 오류는 표면이 돌려준 오류 봉투를 통째 message 로 싣는다 — 바깥 message 에 가림을 걸면 JSON
                    // 키가 다 '' 가 되고 이스케이프된 따옴표가 짝을 잃어, 이름만 다른 오류는 갈리고 다른 오류는 한 꼴이 된다.
                    error = innermost(error);
                    String message = normalize(error.path("message").asText(""));
                    return Hashes.sha256Hex(error.get("code").asText() + "\n"
                            + NUMBER.matcher(QUOTED_VALUE.matcher(message).replaceAll("''")).replaceAll("0"));
                }
            } catch (Exception e) {
                // 읽지 못한 봉투는 가리지 않고 통째로 견준다.
            }
        }
        return Hashes.sha256Hex(normalize(response));
    }

    // 필수 인자가 빠졌다는 handler 의 거절 — 무엇을 넣었든 그 칸이 비어 같은 답이 온다. INVALID_ARGUMENT 는 넣지 않는다:
    // "Join not found"·"Table not found" 처럼 넣은 값으로 찾은 결과에도 쓰여, 오류로 묶으면 이름을 바꿔 가며 찾는 탐색이 막힌다.
    // 가장 안쪽 봉투로 본다 — 데이터 표면 도구의 거절은 바깥 DATA_SURFACE_ERROR 에 싸여 온다.
    private static boolean isMissingArgument(String response) {
        if (!ToolResponse.isError(response)) {
            return false;
        }
        try {
            JsonNode error = innermost(MAPPER.readTree(response).path("error"));
            return ToolResponse.MISSING_ARGUMENT.equals(error.path("code").asText(null));
        } catch (Exception e) {
            return false;
        }
    }

    private static JsonNode innermost(JsonNode error) {
        for (int depth = 0; depth < MAX_UNWRAP; depth++) {
            JsonNode inner = innerError(error.path("message").asText(""));
            if (inner == null) {
                break;
            }
            error = inner;
        }
        return error;
    }

    /** message 가 그 자체로 오류 봉투면 그 error, 아니면 null. */
    private static JsonNode innerError(String message) {
        String text = message.strip();
        if (!text.startsWith("{")) {
            return null;
        }
        try {
            JsonNode root = MAPPER.readTree(text);
            JsonNode error = root.path("error");
            return root.path("success").isBoolean() && !root.path("success").asBoolean()
                    && error.path("code").isTextual() ? error : null;
        } catch (Exception e) {
            return null;
        }
    }

    private String warning(String tool, int times, String arguments, String error, boolean notRun) {
        if (notRun) {
            return "WARN: do not make this call again the same way. Your call to " + tool + " has come back with the "
                    + "same error " + times + " times" + quote(error) + ".\n" + FIX_NOT_RUN + "\n"
                    + (guard.finalOnLimit() ? WARNING_TAIL_FINAL_NOT_RUN : WARNING_TAIL_NOT_RUN);
        }
        String tail = guard.finalOnLimit() ? WARNING_TAIL_FINAL : WARNING_TAIL;
        String sent = arguments == null || arguments.isEmpty() ? "this call" : "the same arguments (" + arguments + ")";
        if (error == null) {
            return "WARN: do not send this call again. You have sent " + sent + " " + times + " times and got the same "
                    + "result each time.\n" + FIX_RESULT + "\n" + tail;
        }
        return "WARN: do not send this call again. You have sent " + sent + " " + times + " times and got the same "
                + "error each time" + quote(error) + ".\n" + FIX_ERROR + "\n" + tail;
    }

    private static String notRunRefusal(String tool, int times, String error) {
        return "ERROR: not run. Your call to " + tool + " came back with the same error " + times + " times"
                + quote(error) + ". Change what the error names, or answer the user now with what you tried and why it "
                + "failed. Making it again the same way ends this turn.";
    }

    private static String quote(String error) {
        return error == null ? "" : " — " + error;
    }

    private static String names(String arguments) {
        return arguments == null || arguments.isEmpty() ? "" : " (" + arguments + ")";
    }

    /** 보낸 인자의 이름들 — 값은 싣지 않는다. 읽지 못하거나 인자가 없으면 빈 문자열. */
    private static String argumentNames(String toolCallJson) {
        try {
            JsonNode arguments = MAPPER.readTree(toolCallJson).path("arguments");
            List<String> names = new ArrayList<>();
            arguments.fieldNames().forEachRemaining(names::add);
            return String.join(", ", names);
        } catch (Exception e) {
            return "";
        }
    }

    /** 오류 봉투면 "code: message"(message 는 공백을 접고 {@value #QUOTE_MAX}자까지), 아니면 null. */
    private static String errorOf(String response) {
        if (!ToolResponse.isError(response)) {
            return null;
        }
        try {
            JsonNode error = MAPPER.readTree(response).path("error");
            if (!error.path("code").isTextual()) {
                return null;
            }
            String message = BLANKS.matcher(error.path("message").asText("")).replaceAll(" ").trim();
            if (message.length() > QUOTE_MAX) {
                message = message.substring(0, QUOTE_MAX) + "…";
            }
            return message.isEmpty() ? error.get("code").asText() : error.get("code").asText() + ": " + message;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 마지막 회차의 tool 결과 메시지를 자리로 찾아 경고를 잇는다. 그 회차의 assistant 메시지 바로 뒤에 tool 결과가 호출과
     * 같은 차례로 하나씩 서고(결과 뒤의 follow-up 은 user 메시지다), 세어 온 호출도 같은 차례로 쌓인다 — 그래서 끝에서 k 번째
     * 호출이 끝에서 k 번째 결과다.
     */
    // call id 로 찾지 않는다: id 를 주지 않는 모델은 tool 이름을 id 로 써서 한 회차에 같은 id 가 둘일 수 있다. 다음 LLM 호출
    // 전이라 이 결과는 아직 보낸 적이 없다 — 이미 보낸 prefix 를 고치지 않으니 prompt cache 도 그대로고, mid-turn 압축은 다음
    // LLM 호출 직전에 돌아 이 사이에 대화를 바꾸지 않는다. 앞 회차의 호출(이미 모델이 읽었다)에는 붙이지 않는다.
    private static void warnInLatestRound(List<LlmMessage> messages, int seen, List<Warning> warnings) {
        if (messages == null) {
            return;
        }
        int end = messages.size();
        while (end > 0 && "user".equals(messages.get(end - 1).getRole())) {
            end--;
        }
        int start = end;
        while (start > 0 && "tool".equals(messages.get(start - 1).getRole())) {
            start--;
        }
        List<ToolCall> calls = start > 0 ? messages.get(start - 1).getToolCalls() : null;
        int results = end - start;
        if (calls == null || calls.size() != results) {
            log.debug("마지막 회차의 tool 결과를 호출과 짝짓지 못해 같은 호출 반복 경고를 싣지 않는다 - calls: {}, results: {}",
                    calls != null ? calls.size() : 0, results);
            return;
        }
        for (Warning warning : warnings) {
            int index = results - (seen - warning.ordinal());
            if (index < 0 || !calls.get(index).getName().equalsIgnoreCase(warning.tool())) {
                continue;
            }
            LlmMessage result = messages.get(start + index);
            result.setContent(ToolResponse.followedBy(result.getContent(), warning.note()));
        }
    }

    // 한 회차에 tool 하나씩 부르면 회차가 먼저 소진돼 이 상한은 걸리지 않는다 — 크래시가 아니라 조용히 죽은 설정이라
    // 켰다고 믿기 쉽다. 값을 고쳐 잡지는 않는다: 클램프하면 운영자가 적은 값이 log 에도 화면에도 남지 않는다.
    public static void warnIfUnreachable(String node, int cap, int maxIterations) {
        if (maxIterations > 0 && cap > maxIterations) {
            log.warn("{} 의 같은 호출 반복 상한({})이 반복 상한({})보다 큽니다 - 반복 상한에 먼저 걸려 같은 호출 반복 상한은 "
                    + "발동하지 않습니다. maxRepeatedFailures 를 낮추거나 maxIterations 를 올리세요",
                    node, cap, maxIterations);
        }
    }

    static String normalize(String text) {
        if (text == null) {
            return "";
        }
        String masked = UUID_LIKE.matcher(text).replaceAll("<id>");
        masked = TIMESTAMP.matcher(masked).replaceAll("<time>");
        masked = OPAQUE_TOKEN.matcher(masked).replaceAll("<token>");
        masked = RESULT_INDEX.matcher(masked).replaceAll("$1<index>");
        return BLANKS.matcher(masked).replaceAll(" ").trim();
    }

    /** {@code arguments} 는 보낸 인자 이름, {@code error} 는 오류 봉투의 "code: message" — 없으면 null. */
    private record Count(String outcome, int times, String arguments, String error) {}

    private record Warning(int ordinal, String tool, String note) {}

    public record Trip(String tool, int cap) {

        /** loop 가 왜 멈췄나 — 회차 상한으로 멈출 때 남기는 글과 같은 자리에 선다. */
        public String reason() {
            return String.format("%s 를 같은 인자로 같은 결과를 받으며 되풀이해 불러 같은 호출 반복 상한(%d) 도달", tool, cap);
        }
    }
}
