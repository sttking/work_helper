package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: boundary — the screens this surface carries for its tools (MCP Apps, {@code ui://}) are what
 *          {@code resources/list} names and {@code resources/read} gives, on the surfaces that serve data and no other.
 *          Each is one HTML page that calls nothing outside it: a host's policy is the default and an air-gapped
 *          deployment has no outside to call.
 *
 * Rule: MSF-SC13
 */
class McpUiResourcesTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode respond(McpSurface surface, String method, String uri) {
        var params = MAPPER.createObjectNode();
        if (uri != null) {
            params.put("uri", uri);
        }
        return McpSkillsResponder.respond(surface, method, params, List.of()).result();
    }

    @Test
    void everyScreenIsListedAndReadAsOneHtmlPageOnTheDataSurfaces() {
        JsonNode listed = respond(McpSurface.ONE, "resources/list", null).path("resources");

        assertThat(listed).extracting(r -> r.path("uri").asText())
                .containsExactlyElementsOf(McpUiResources.ALL.stream().map(McpUiResources.Entry::uri).toList());
        for (McpUiResources.Entry screen : McpUiResources.ALL) {
            JsonNode content = respond(McpSurface.DATA, "resources/read", screen.uri()).path("contents").path(0);
            assertThat(content.path("mimeType").asText()).isEqualTo("text/html;profile=mcp-app");
            assertThat(content.path("text").asText()).startsWith("<!DOCTYPE html>");
        }
        assertThat(respond(McpSurface.BOT, "resources/list", null).path("resources")).isEmpty();
    }

    @Test
    void aScreenNamesNothingOutsideItself() {
        for (McpUiResources.Entry screen : McpUiResources.ALL) {
            String page = McpUiResources.body(screen);
            assertThat(page).as(screen.name()).doesNotContainPattern("(?i)https?://")
                    .doesNotContainPattern("(?i)<(script|link|img|iframe)[^>]*\\ssrc=")
                    .doesNotContainPattern("(?i)<link[^>]*\\shref=");
        }
    }

    @Test
    void theScreenOfShapedSqlIsOneThisSurfaceCarries() {
        assertThat(McpUiResources.find(McpShapedSqlTool.UI_URI)).isPresent();
        assertThat(McpUiResources.find("ui://quvi-data/nothing")).isEmpty();
    }
}
