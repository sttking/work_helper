package com.daquv.quviagent.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

/** What the contract tests read: the fixtures under contracts/fixtures, found relative to the module directory. */
final class Contracts {

    static final Path FIXTURE_DIR = Path.of("..", "contracts", "fixtures");
    static final String FORWARD_COMPAT = "forward-compat-";

    /** The mapper the agent runs with: Spring Boot's own, which ignores properties it does not know. */
    static final ObjectMapper MAPPER = Jackson2ObjectMapperBuilder.json().build();

    private Contracts() {
    }

    /** One fixture; the file name is {@code [forward-compat-]<area>.<name>.<case>.json}. */
    record Fixture(Path path, String area, String name, boolean forwardCompat, JsonNode json) {
        String key() {
            return area + "." + name;
        }
    }

    static List<Fixture> fixtures() {
        try (Stream<Path> files = Files.list(FIXTURE_DIR.resolve("valid"))) {
            return files.filter(p -> p.getFileName().toString().endsWith(".json")).sorted().map(Contracts::fixture)
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Fixture fixture(Path path) {
        String file = path.getFileName().toString();
        boolean forward = file.startsWith(FORWARD_COMPAT);
        String[] parts = (forward ? file.substring(FORWARD_COMPAT.length()) : file).split("\\.");
        try {
            return new Fixture(path, parts[0], parts[1], forward, MAPPER.readTree(Files.readString(path)));
        } catch (IOException e) {
            throw new UncheckedIOException(path.toString(), e);
        }
    }

    static List<JsonNode> streamEvents() {
        return streamEvents("basic-workflow.ndjson");
    }

    static List<JsonNode> streamEvents(String file) {
        try {
            List<JsonNode> events = new ArrayList<>();
            for (String line : Files.readAllLines(FIXTURE_DIR.resolve("stream").resolve(file))) {
                events.add(MAPPER.readTree(line));
            }
            return events;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
