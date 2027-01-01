package com.daquv.quviagent.store;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.daquv.quviagent.runtime.loop.GenerationInput;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.StreamReadConstraints;

/**
 * 한 LLM 호출의 입력을 같은 턴의 앞 호출과 다른 것만으로 적고, 전체로 되살린다. 도는 턴은 호출마다 그때까지의 대화와 도구 정의를 다시
 * 보내므로 전체를 적으면 기록이 호출 수의 제곱으로 는다.
 *
 * <p>적는 꼴은 둘이다. 앞 호출이 없거나 겹치는 것이 적으면 {@link GenerationInput#toStoredFields()} 그대로이고, 아니면 {@link #FIELD} 칸
 * 하나다(toolChoice 와 바뀐 systemPrompt 는 제 칸에 그대로 선다):
 * <pre>{"base":"앞 호출의 id","systemPrompt":true,"messages":{"runs":[[0,12],[2]],"added":[…]},"tools":{…}}</pre>
 * {@code systemPrompt} 는 앞 호출과 같을 때만, {@code tools} 는 도구가 있을 때만 있다. {@code runs} 의 {@code [from,count]} 는 앞 호출의
 * 그 자리에서, {@code [count]} 는 {@code added} 에서 차례로 가져온다.
 *
 * <p>계약: 가리키는 것은 같은 Workflow 의 앞 호출뿐이다 — 보관 기간 정리가 턴 단위로 지우므로 다른 턴을 가리키면 그 턴이 지워질 때 남은
 * 기록을 되살릴 수 없다.
 */
final class GenerationInputDelta {

    static final String FIELD = "inputDelta";

    private static final String BASE = "base";
    private static final String RUNS = "runs";
    private static final String ADDED = "added";

    // 기록은 크기를 재지 않고 썼다 — 읽을 때 글 길이 상한에 걸려 되살리지 못하는 일이 없게 한다.
    private static final JsonFactory JSON = JsonFactory.builder().streamReadConstraints(StreamReadConstraints.builder()
            .maxStringLength(Integer.MAX_VALUE).maxNestingDepth(Integer.MAX_VALUE).maxNumberLength(Integer.MAX_VALUE)
            .build()).build();

    /** 기록한 호출이 보낸 것의 지문 — 글을 쥐지 않는다. 도는 턴마다 하나씩 메모리에 남는다. */
    record Sent(String generationId, String systemPrompt, List<String> messages, List<String> tools) {
    }

    record Encoded(Map<String, String> fields, Sent sent) {
    }

    private record Input(String systemPrompt, List<String> messages, List<String> tools) {
    }

    private record Run(int from, int count) {
        // from 이 음수면 added 에서 온다.
        boolean added() {
            return from < 0;
        }
    }

    private record Items(List<Run> runs, List<String> added) {
    }

    private record Delta(String base, boolean sameSystemPrompt, Items messages, Items tools) {
    }

    private GenerationInputDelta() {
    }

    /** @param before 같은 Workflow 에서 마지막으로 기록한 호출. 없으면 null */
    static Encoded encode(String generationId, GenerationInput input, Sent before) {
        List<String> messages = input.messageJsons();
        List<String> tools = input.toolJsons();
        Sent sent = new Sent(generationId, input.systemPrompt() == null ? null : digest(input.systemPrompt()),
                messages.stream().map(GenerationInputDelta::digest).toList(),
                tools.stream().map(GenerationInputDelta::digest).toList());
        Map<String, String> whole = input.toStoredFields();
        if (before == null) {
            return new Encoded(whole, sent);
        }
        boolean samePrompt = sent.systemPrompt() != null && sent.systemPrompt().equals(before.systemPrompt());
        StringBuilder delta = new StringBuilder("{\"" + BASE + "\":\"" + before.generationId() + '"');
        if (samePrompt) {
            delta.append(",\"" + GenerationInput.FIELD_SYSTEM_PROMPT + "\":true");
        }
        appendItems(delta, GenerationInput.FIELD_MESSAGES, messages, sent.messages(), before.messages());
        if (!tools.isEmpty()) {
            appendItems(delta, GenerationInput.FIELD_TOOLS, tools, sent.tools(), before.tools());
        }
        delta.append('}');
        Map<String, String> fields = new LinkedHashMap<>(whole);
        fields.remove(GenerationInput.FIELD_MESSAGES);
        fields.remove(GenerationInput.FIELD_TOOLS);
        if (samePrompt) {
            fields.remove(GenerationInput.FIELD_SYSTEM_PROMPT);
        }
        fields.put(FIELD, delta.toString());
        return new Encoded(chars(fields) < chars(whole) ? fields : whole, sent);
    }

    /**
     * @param stored 호출 id → 그 호출의 칸들. 없으면 빈 맵
     * @return {@link GenerationInput#toStoredFields()} 가 준 것과 같은 칸과 글. 입력을 남기지 않은 호출이면 빈 맵
     * @throws IllegalStateException 가리키는 앞 호출의 기록이 없을 때 — 모자란 입력을 온전한 것처럼 주지 않는다
     */
    static Map<String, String> restore(String generationId, Function<String, Map<String, String>> stored) {
        Map<String, String> asked = stored.apply(generationId);
        Deque<Delta> deltas = new ArrayDeque<>();
        Deque<Map<String, String>> rows = new ArrayDeque<>();
        Map<String, String> row = asked;
        while (row.containsKey(FIELD)) {
            Delta delta = parse(row.get(FIELD));
            deltas.push(delta);
            rows.push(row);
            row = stored.apply(delta.base());
            if (!row.containsKey(FIELD) && !row.containsKey(GenerationInput.FIELD_MESSAGES)) {
                throw new IllegalStateException("the input of LLM call " + delta.base() + " is missing");
            }
        }
        if (deltas.isEmpty()) {
            Map<String, String> whole = new LinkedHashMap<>();
            for (String field : List.of(GenerationInput.FIELD_SYSTEM_PROMPT, GenerationInput.FIELD_MESSAGES,
                    GenerationInput.FIELD_TOOLS, GenerationInput.FIELD_TOOL_CHOICE)) {
                putIfPresent(whole, field, row.get(field));
            }
            return whole;
        }
        Input input = new Input(row.get(GenerationInput.FIELD_SYSTEM_PROMPT),
                elements(row.get(GenerationInput.FIELD_MESSAGES)), elements(row.get(GenerationInput.FIELD_TOOLS)));
        while (!deltas.isEmpty()) {
            Delta delta = deltas.pop();
            Map<String, String> own = rows.pop();
            input = new Input(delta.sameSystemPrompt() ? input.systemPrompt() : own.get(GenerationInput.FIELD_SYSTEM_PROMPT),
                    resolve(delta.messages(), input.messages()), resolve(delta.tools(), input.tools()));
        }
        Map<String, String> whole = new LinkedHashMap<>();
        putIfPresent(whole, GenerationInput.FIELD_SYSTEM_PROMPT, input.systemPrompt());
        whole.put(GenerationInput.FIELD_MESSAGES, GenerationInput.array(input.messages()));
        if (!input.tools().isEmpty()) {
            whole.put(GenerationInput.FIELD_TOOLS, GenerationInput.array(input.tools()));
        }
        putIfPresent(whole, GenerationInput.FIELD_TOOL_CHOICE, asked.get(GenerationInput.FIELD_TOOL_CHOICE));
        return whole;
    }

    // ===== 쓰기 =====

    private static void appendItems(StringBuilder out, String field, List<String> items, List<String> digests,
                                    List<String> before) {
        Map<String, Integer> places = new HashMap<>();
        for (int i = 0; i < before.size(); i++) {
            places.putIfAbsent(before.get(i), i);
        }
        List<Run> runs = new ArrayList<>();
        List<String> added = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            Run last = runs.isEmpty() ? null : runs.get(runs.size() - 1);
            int next = last == null || last.added() ? -1 : last.from() + last.count();
            // 이어지던 자리를 먼저 본다 — 같은 글이 여러 번 있어도 구간이 끊기지 않는다.
            Integer place = next >= 0 && next < before.size() && before.get(next).equals(digests.get(i)) ? Integer.valueOf(next)
                    : places.get(digests.get(i));
            if (place == null) {
                added.add(items.get(i));
            }
            boolean continues = last != null && (place == null ? last.added() : place == next);
            if (continues) {
                runs.set(runs.size() - 1, new Run(last.from(), last.count() + 1));
            } else {
                runs.add(new Run(place == null ? -1 : place, 1));
            }
        }
        out.append(",\"").append(field).append("\":{\"" + RUNS + "\":[");
        for (int i = 0; i < runs.size(); i++) {
            Run run = runs.get(i);
            out.append(i == 0 ? "[" : ",[");
            if (!run.added()) {
                out.append(run.from()).append(',');
            }
            out.append(run.count()).append(']');
        }
        out.append("],\"" + ADDED + "\":").append(GenerationInput.array(added)).append('}');
    }

    private static long chars(Map<String, String> fields) {
        return fields.values().stream().mapToLong(String::length).sum();
    }

    private static String digest(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // ===== 읽기 =====

    private static List<String> resolve(Items items, List<String> before) {
        List<String> out = new ArrayList<>();
        int added = 0;
        for (Run run : items.runs()) {
            if (run.added()) {
                out.addAll(items.added().subList(added, added + run.count()));
                added += run.count();
            } else {
                out.addAll(before.subList(run.from(), run.from() + run.count()));
            }
        }
        return out;
    }

    private static Delta parse(String text) {
        try (JsonParser p = JSON.createParser(text)) {
            String base = null;
            boolean samePrompt = false;
            Items messages = new Items(List.of(), List.of());
            Items tools = messages;
            p.nextToken();
            while (p.nextToken() == JsonToken.FIELD_NAME) {
                String name = p.currentName();
                p.nextToken();
                switch (name) {
                    case BASE -> base = p.getText();
                    case GenerationInput.FIELD_SYSTEM_PROMPT -> samePrompt = p.getBooleanValue();
                    case GenerationInput.FIELD_MESSAGES -> messages = items(p, text);
                    case GenerationInput.FIELD_TOOLS -> tools = items(p, text);
                    default -> p.skipChildren();
                }
            }
            return new Delta(base, samePrompt, messages, tools);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Items items(JsonParser p, String text) throws IOException {
        List<Run> runs = new ArrayList<>();
        List<String> added = List.of();
        while (p.nextToken() == JsonToken.FIELD_NAME) {
            String name = p.currentName();
            p.nextToken();
            if (ADDED.equals(name)) {
                added = elements(p, text);
            } else {
                while (p.nextToken() == JsonToken.START_ARRAY) {
                    int first = p.nextIntValue(0);
                    if (p.nextToken() == JsonToken.END_ARRAY) {
                        runs.add(new Run(-1, first));
                    } else {
                        runs.add(new Run(first, p.getIntValue()));
                        p.nextToken();
                    }
                }
            }
        }
        return new Items(runs, added);
    }

    private static List<String> elements(String array) {
        if (array == null) {
            return List.of();
        }
        try (JsonParser p = JSON.createParser(array)) {
            p.nextToken();
            return elements(p, array);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // 원소를 풀어 다시 적지 않고 글에서 잘라 낸다 — 숫자의 적힌 꼴까지 처음과 같다.
    private static List<String> elements(JsonParser p, String text) throws IOException {
        List<String> out = new ArrayList<>();
        while (p.nextToken() != JsonToken.END_ARRAY) {
            int from = (int) p.currentTokenLocation().getCharOffset();
            p.skipChildren();
            out.add(text.substring(from, (int) p.currentLocation().getCharOffset()));
        }
        return out;
    }

    private static void putIfPresent(Map<String, String> fields, String field, String text) {
        if (text != null) {
            fields.put(field, text);
        }
    }
}
