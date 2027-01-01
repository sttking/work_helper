package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * invariant — the product is delivered under names customers choose, and a model repeats the words it is given: no
 * instructions, standard tool, prompt or Product skill of the data server names the product, and no card wording does.
 *
 * Rule: QRG-I7
 */
class NoProductNameForTheModelTest {

    // Longer identifiers (quviBot, QUVI_BOT, web_quvi) are names code matches, not the product's.
    private static final Pattern NAMED = Pattern.compile("(?<![A-Za-z0-9_])(quring|quvi)(?![A-Za-z0-9_])|큐비|큐링",
            Pattern.CASE_INSENSITIVE);
    // What a page's script calls, and the log source GetLog takes as an argument.
    private static final Pattern KEPT = Pattern.compile("(window\\.|\\b)quvi\\.(chart|format|endpoints?)\\b"
            + "|\"quvi\", \"web_quvi\"|\"quvi: this server|in quvi calls|\\) in quvi, and|one call to quvi\\)"
            + "|workflowId for quvi,");

    @Test
    void whatTheModelReadsNamesNoProduct() throws IOException {
        Map<String, String> texts = new LinkedHashMap<>();
        texts.put("instructions, data", McpServer.INSTRUCTIONS_DATA);
        texts.put("instructions, one door", McpServer.INSTRUCTIONS_ONE);
        texts.put("instructions, operator tools", McpServer.INSTRUCTIONS_BOT);
        texts.put("instructions, on a Branch", McpServer.INSTRUCTIONS_DATA_ON_A_BRANCH);
        PathMatchingResourcePatternResolver found = new PathMatchingResourcePatternResolver();
        for (String pattern : List.of("classpath:/seed/tools.yaml", "classpath:/seed/prompts/**/*.prompt",
                "classpath:/seed/skills/**/*.md", "classpath:/words/card.*.json")) {
            Resource[] files = found.getResources(pattern);
            assertThat(files).as(pattern).isNotEmpty();
            for (Resource r : files) {
                texts.put(r.getURL().getPath().replaceFirst(".*/classes/", ""),
                        withoutComments(r.getContentAsString(StandardCharsets.UTF_8), r.getFilename()));
            }
        }

        List<String> naming = new ArrayList<>();
        texts.forEach((where, text) -> {
            String read = KEPT.matcher(text).replaceAll("");
            NAMED.matcher(read).results().forEach(m -> naming.add(where + ": "
                    + read.substring(Math.max(0, m.start() - 60), Math.min(read.length(), m.end() + 20))));
        });
        assertThat(naming).isEmpty();
    }

    private static String withoutComments(String text, String file) {
        return !file.endsWith(".yaml") ? text : text.lines().filter(line -> !line.stripLeading().startsWith("#"))
                .collect(Collectors.joining("\n"));
    }
}
