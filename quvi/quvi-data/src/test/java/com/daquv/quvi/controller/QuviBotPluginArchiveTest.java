package com.daquv.quvi.controller;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.config.bootstrap.SeedPromptLanguage;
import com.daquv.quvi.entity.AgentType;
import com.daquv.quvi.service.agentcustomcontext.ProductSkills;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 배포가 내는 quvibot plugin 꾸러미는 같은 내용이면 같은 바이트이고, marketplace.json 이 싣는 sha256 이
 * 내려받는 zip 의 것과 같다(다르면 Claude Code 가 설치를 거절한다). 꾸러미는 이 배포의 /mcp/data 연결(서버 이름 data)과 agent 의 제품
 * skill 을 담는다.
 *
 * Rule: MSF-IP1, MSF-IP2
 */
class QuviBotPluginArchiveTest {

    @SuppressWarnings("unchecked")
    private final QuviBotPluginController controller = new QuviBotPluginController(
            (ObjectProvider<BuildProperties>) mock(ObjectProvider.class), new PublicBaseUrl("https://quvi.example.com/"),
            new SeedPromptLanguage("ko"));

    @Test
    void theSameDeploymentAlwaysServesTheSameBytes_andTheMarketplacePinsThem() throws Exception {
        byte[] first = controller.archive();
        byte[] second = controller.archive();
        assertThat(second).isEqualTo(first);

        JsonNode marketplace = controller.marketplace().getBody();
        JsonNode source = marketplace.path("plugins").get(0).path("source");
        assertThat(source.path("source").asText()).isEqualTo("archive");
        assertThat(source.path("url").asText()).startsWith("https://quvi.example.com/plugins/quvibot-");
        assertThat(source.path("sha256").asText())
                .isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(first)));
    }

    @Test
    void theBundleConnectsToThisDeploymentAndCarriesTheProductSkills() throws Exception {
        Map<String, String> files = unzip(controller.archive());

        assertThat(files).containsKey(".claude-plugin/plugin.json");
        JsonNode mcp = new ObjectMapper().readTree(files.get(".mcp.json"));
        assertThat(mcp.path("mcpServers").fieldNames()).toIterable().containsExactly("data");
        assertThat(mcp.path("mcpServers").path("data").path("url").asText())
                .isEqualTo("https://quvi.example.com/mcp/data");
        long skills = files.keySet().stream().filter(n -> n.startsWith("skills/") && n.endsWith("/SKILL.md")).count();
        assertThat(skills).isEqualTo(ProductSkills.forAgent(AgentType.BOT, "ko").size());
        files.entrySet().stream().filter(e -> e.getKey().endsWith("/SKILL.md")).forEach(e ->
                assertThat(e.getValue()).startsWith("---\nname: "));
    }

    private static Map<String, String> unzip(byte[] zip) throws IOException {
        Map<String, String> out = new HashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                out.put(e.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return out;
    }
}
