package com.daquv.quviagent.contract;

import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;

/** 대화 API 시험이 계약 예제를 읽는 길 — 같은 패키지의 {@link Contracts} 를 다른 패키지의 시험에 열어 준다. */
public final class StreamExamples {

    public static final ObjectMapper MAPPER = Contracts.MAPPER;

    private StreamExamples() {
    }

    /** 스트림 예제 파일들과 이벤트 예제 파일의 이벤트들. */
    public static List<JsonNode> events() {
        List<JsonNode> out = new ArrayList<>(Contracts.streamEvents());
        out.addAll(Contracts.streamEvents("two-people.ndjson"));
        out.addAll(Contracts.streamEvents("subagent-workflow.ndjson"));
        out.addAll(Contracts.streamEvents("requester-scope.ada.ndjson"));
        out.addAll(Contracts.streamEvents("requester-scope.bo.ndjson"));
        for (Contracts.Fixture fixture : Contracts.fixtures()) {
            if (fixture.name().startsWith("event-") && !fixture.forwardCompat()) {
                out.add(fixture.json());
            }
        }
        return out;
    }

    /** 이 이벤트의 키(와 entry 의 키)가 같은 {@code type} 의 예제 어느 하나의 키 안에 든다. */
    public static boolean keysOfSomeExample(JsonNode event) {
        String type = event.path("type").asText();
        for (JsonNode example : events()) {
            if (type.equals(example.path("type").asText()) && subset(event, example)
                    && (!Unions.hasEntry(event) || entryKeysFit(Unions.entryOf(event)))) {
                return true;
            }
        }
        return false;
    }

    private static boolean entryKeysFit(JsonNode entry) {
        String entryType = entry.path("type").asText();
        for (JsonNode example : events()) {
            JsonNode exampleEntry = Unions.entryOf(example);
            if (entryType.equals(exampleEntry.path("type").asText()) && subset(entry, exampleEntry)) {
                return true;
            }
        }
        for (Contracts.Fixture fixture : Contracts.fixtures()) {
            if (fixture.name().startsWith("entry-") && entryType.equals(fixture.json().path("type").asText())
                    && subset(entry, fixture.json())) {
                return true;
            }
        }
        return false;
    }

    private static boolean subset(JsonNode actual, JsonNode example) {
        Set<String> allowed = new HashSet<>();
        for (Iterator<String> it = example.fieldNames(); it.hasNext();) {
            allowed.add(it.next());
        }
        for (Iterator<String> it = actual.fieldNames(); it.hasNext();) {
            String name = it.next();
            if (!allowed.contains(name) && !"message".equals(name) && !"node".equals(name)) {
                return false;
            }
        }
        return true;
    }
}
