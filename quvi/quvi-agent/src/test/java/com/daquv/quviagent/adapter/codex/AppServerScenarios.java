package com.daquv.quviagent.adapter.codex;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/** codex-app-server 의 예제 — 실제 {@code codex app-server} 가 내는 모양을 줄 단위 단계로 적은 파일들. */
final class AppServerScenarios {

    static final Path DIR = Path.of("..", "contracts", "fixtures", "codex-app-server", "scenarios");

    private AppServerScenarios() {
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
