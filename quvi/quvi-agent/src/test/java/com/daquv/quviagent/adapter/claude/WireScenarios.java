package com.daquv.quviagent.adapter.claude;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/** orchestrator-wire 의 예제 — 사이드카 시험이 읽는 것과 같은 파일이다. */
final class WireScenarios {

    static final Path DIR = Path.of("..", "contracts", "fixtures", "orchestrator-wire", "scenarios");

    private WireScenarios() {
    }

    static List<JsonNode> read(String name) {
        try {
            return Files.readAllLines(DIR.resolve(name + ".ndjson")).stream().filter(l -> !l.isBlank()).map(l -> {
                try {
                    return JsonMappers.DEFAULT.readTree(l);
                } catch (IOException e) {
                    throw new UncheckedIOException(l, e);
                }
            }).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static List<String> names() {
        try (var files = Files.list(DIR)) {
            return files.map(p -> p.getFileName().toString()).filter(f -> f.endsWith(".ndjson"))
                    .map(f -> f.substring(0, f.length() - ".ndjson".length())).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
