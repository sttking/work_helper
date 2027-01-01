package com.daquv.quvi.service.mcp.server;

import com.daquv.quvi.agent.common.tool.BranchWriteTools;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — BOT 표면에 실린 쓰기 도구는 자기 설명·인자가 먼저 읽으라고 가리키는 List/Get 도구와 함께 건너간다. 읽기 없이
 *          쓰기만 건너가면 밖의 agent 는 쓸 대상의 현재 이름·상태를 알 길이 없다.
 *
 * Rule: MSF-I9
 */
class McpBotSurfaceWriteReadsTest {

    @Test
    void everyWriteOnTheBotSurfaceComesWithTheReadsItNames() throws Exception {
        Map<String, String> seedText = new LinkedHashMap<>();
        Set<String> bot = new HashSet<>();
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("seed/tools.yaml")) {
            for (JsonNode tool : JsonMappers.YAML.readTree(in).path("tools")) {
                seedText.put(tool.path("name").asText(),
                        tool.path("description").asText() + "\n" + tool.path("parameters").asText());
                for (JsonNode node : tool.path("defaultIn")) {
                    if ("QUVI_BOT".equals(node.asText())) {
                        bot.add(tool.path("name").asText());
                    }
                }
            }
        }

        List<String> missing = new ArrayList<>();
        for (ToolName write : BranchWriteTools.WRITES) {
            if (!bot.contains(write.wire())) {
                continue;
            }
            String text = seedText.getOrDefault(write.wire(), "");
            for (String read : seedText.keySet()) {
                boolean isRead = read.startsWith("List") || read.startsWith("Get");
                if (isRead && Pattern.compile("\\b" + read + "\\b").matcher(text).find() && !bot.contains(read)) {
                    missing.add(write.wire() + " -> " + read);
                }
            }
        }
        assertThat(missing).isEmpty();
    }
}
