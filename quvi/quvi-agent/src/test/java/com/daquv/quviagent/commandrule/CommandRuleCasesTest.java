package com.daquv.quviagent.commandrule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.daquv.quviagent.commandrule.CommandRules.Options;
import com.daquv.quviagent.commandrule.CommandRules.PathOp;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * invariant — the server's copy of the base rules judges every command of the shared case corpus exactly as the app's copy
 * does: the same verdict, the same reasons (part, words, source) in the same order, and the same reason it runs at once. The
 * corpus is the one file the app's own test reads too, so a rule changed on one side alone fails here or there.
 *
 * Rule: RD-I2a, RD-I3, RD-I3a, RD-I3b, RD-I3c, RD-I32, RD-A4
 */
class CommandRuleCasesTest {

    // The app's tree, not a copy: the image build puts it beside the module as in the repository (quvi-agent/Dockerfile).
    static final Path CORPUS = Path.of("..", "quvi-desktop", "contracts", "fixtures", "command-rules.cases.json");

    private static final ObjectMapper MAPPER = new ObjectMapper();

    static List<JsonNode> cases() {
        return corpusList("cases");
    }

    static List<JsonNode> sudoCases() {
        return corpusList("sudo");
    }

    private static List<JsonNode> corpusList(String name) {
        try {
            List<JsonNode> out = new ArrayList<>();
            MAPPER.readTree(Files.readString(CORPUS)).get(name).forEach(out::add);
            return out;
        } catch (IOException e) {
            throw new IllegalStateException("the case corpus is not readable at " + CORPUS.toAbsolutePath(), e);
        }
    }

    static Stream<Arguments> corpus() {
        List<JsonNode> cases = cases();
        List<Arguments> out = new ArrayList<>();
        for (int i = 0; i < cases.size(); i++) {
            JsonNode c = cases.get(i);
            String label = c.has("op") ? c.get("op").asText() + " " + c.get("path").asText() : c.get("command").asText();
            out.add(Arguments.of(i, label, c));
        }
        return out.stream();
    }

    @Test
    void theCorpusHoldsBothKindsBothVerdictsAndEveryReasonACallRunsAtOnce() {
        List<JsonNode> cases = cases();
        assertTrue(cases.size() > 800, "cases: " + cases.size());
        Set<String> seen = new HashSet<>();
        for (JsonNode c : cases) {
            JsonNode e = c.get("expect");
            seen.add((c.has("op") ? "path" : c.get("kind").asText()) + ":" + e.get("verdict").asText() + ":"
                    + (e.has("autoBecause") ? e.get("autoBecause").asText() : ""));
        }
        for (String k : List.of("ship:auto:read-only", "ship:ask:", "fleet:auto:internal", "fleet:auto:read-only", "fleet:ask:",
                "ship:auto:remembered", "path:auto:read-only", "path:auto:internal", "path:ask:")) {
            assertTrue(seen.contains(k), k);
        }
    }

    @ParameterizedTest(name = "#{0} {1}")
    @MethodSource("corpus")
    void judgesAsTheAppDoes(int index, String label, JsonNode c) {
        List<String> alwaysAsk = strings(c.get("alwaysAsk"));
        CommandJudgement got;
        if (c.has("op")) {
            got = CommandRules.judgePath(PathOp.valueOf(c.get("op").asText().toUpperCase(Locale.ROOT)), c.get("path").asText(), alwaysAsk,
                    c.has("kind") ? kind(c.get("kind").asText()) : null, c.has("dir") ? c.get("dir").asText() : null,
                    c.has("content") ? c.get("content").asText().getBytes(StandardCharsets.UTF_8) : null);
        } else {
            JsonNode org = c.get("trustedGitOrg");
            got = CommandRules.judgeCommand(c.get("command").asText(), new Options(
                    kind(c.get("kind").asText()),
                    alwaysAsk,
                    c.path("remembered").asBoolean(false),
                    c.has("cwd") ? c.get("cwd").asText() : null,
                    org == null || org.isNull() ? List.of() : List.of(org.asText())));
        }
        assertEquals(c.get("expect"), MAPPER.valueToTree(got));
        assertFalse(got.askKinds().contains("other"), "a reason no rule named a kind for would be counted under no cause");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("sudoCases")
    void findsTheSameCommandsRunningSudoAsTheAppDoes(JsonNode c) {
        assertEquals(c.get("runs").asBoolean(), CommandRules.runsSudo(c.get("command").asText()));
    }

    // The app and the corpus keep q-play's name for a customer domain.
    private static RuleKind kind(String kind) {
        return switch (kind) {
            case "ship" -> RuleKind.CUSTOMER;
            case "fleet" -> RuleKind.FLEET;
            default -> throw new IllegalArgumentException(kind);
        };
    }

    private static List<String> strings(JsonNode array) {
        List<String> out = new ArrayList<>();
        if (array != null) {
            array.forEach(n -> out.add(n.asText()));
        }
        return out;
    }
}
