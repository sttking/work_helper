package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * Purpose: boundary — Skills 확장의 wire. 한 표면이 그 자리의 custom skill 을 {@code skills/list}·{@code skills/get}·
 *          {@code resources/list}·{@code resources/read} 로 {@code skill://<name>/SKILL.md} 자원으로 내고, 모르는 skill·자원은
 *          {@code -32602} 로 거절한다. 두 revision 과 두 표면이 이 한 곳을 지난다.
 *
 * Rule: MSF-IC1
 */
class McpSkillsResponderTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final McpCustomContext.SkillFile MONTHLY = new McpCustomContext.SkillFile(
            "monthly-close", "How to read the monthly close", "skill://monthly-close/SKILL.md",
            "# Monthly close\n\nUse the closing date.", "sha256:abc", 38L);

    private static JsonNode params(String uri) {
        ObjectNode params = MAPPER.createObjectNode();
        params.put("uri", uri);
        return params;
    }

    private static JsonNode ok(McpSurface surface, String method, JsonNode params) {
        McpSkillsResponder.Answer answer = McpSkillsResponder.respond(surface, method, params, List.of(MONTHLY));
        assertThat(answer.errorMessage()).isNull();
        return answer.result();
    }

    @Test
    void skillsListCarriesFrontmatterAndTheDigestOfTheOneFile() {
        JsonNode skill = ok(McpSurface.BOT, "skills/list", MAPPER.missingNode()).path("skills").path(0);

        assertThat(skill.path("uri").asText()).isEqualTo("skill://monthly-close/SKILL.md");
        assertThat(skill.path("frontmatter").path("name").asText()).isEqualTo("monthly-close");
        assertThat(skill.path("frontmatter").path("description").asText()).isEqualTo("How to read the monthly close");
        JsonNode file = skill.path("resources").path(0);
        assertThat(file.path("uri").asText()).isEqualTo("skill://monthly-close/SKILL.md");
        assertThat(file.path("digest").asText()).isEqualTo("sha256:abc");
        assertThat(file.path("size").asLong()).isEqualTo(38L);
    }

    @Test
    void skillsGetAnswersTheSameEntryAsTheList() {
        JsonNode got = ok(McpSurface.DATA, "skills/get", params(MONTHLY.uri())).path("skill");
        JsonNode listed = ok(McpSurface.DATA, "skills/list", MAPPER.missingNode()).path("skills").path(0);

        assertThat(got).isEqualTo(listed);
    }

    @Test
    void anUnknownSkillIsInvalidParams() {
        McpSkillsResponder.Answer answer = McpSkillsResponder.respond(McpSurface.BOT, "skills/get",
                params("skill://nope/SKILL.md"), List.of(MONTHLY));

        assertThat(answer.result()).isNull();
        assertThat(answer.errorCode()).isEqualTo(-32602);
        assertThat(answer.errorMessage()).isEqualTo("unknown skill: skill://nope/SKILL.md");
    }

    @Test
    void resourcesListOffersTheSkillAsMarkdown_andTheCardOnlyOnTheDataSurface() {
        JsonNode bot = ok(McpSurface.BOT, "resources/list", MAPPER.missingNode()).path("resources");
        JsonNode data = ok(McpSurface.DATA, "resources/list", MAPPER.missingNode()).path("resources");

        assertThat(bot).hasSize(1);
        JsonNode skill = bot.path(0);
        assertThat(skill.path("uri").asText()).isEqualTo(MONTHLY.uri());
        assertThat(skill.path("name").asText()).isEqualTo("monthly-close");
        assertThat(skill.path("description").asText()).isEqualTo("How to read the monthly close");
        assertThat(skill.path("mimeType").asText()).isEqualTo("text/markdown");
        assertThat(skill.path("size").asLong()).isEqualTo(38L);

        assertThat(data).hasSize(McpUiResources.ALL.size() + 1);
        assertThat(data.path(0).path("uri").asText()).isEqualTo(McpDataResponseTool.UI_URI);
        assertThat(data.path(data.size() - 1)).isEqualTo(skill);
    }

    @Test
    void resourcesReadReturnsTheSkillBodyAsMarkdown() {
        JsonNode content = ok(McpSurface.BOT, "resources/read", params(MONTHLY.uri())).path("contents").path(0);

        assertThat(content.path("uri").asText()).isEqualTo(MONTHLY.uri());
        assertThat(content.path("mimeType").asText()).isEqualTo("text/markdown");
        assertThat(content.path("text").asText()).isEqualTo(MONTHLY.content());
    }

    @Test
    void theCardIsAnUnknownResourceOffTheDataSurface() {
        McpSkillsResponder.Answer answer = McpSkillsResponder.respond(McpSurface.BOT, "resources/read",
                params(McpDataResponseTool.UI_URI), List.of(MONTHLY));

        assertThat(answer.result()).isNull();
        assertThat(answer.errorCode()).isEqualTo(-32602);
        assertThat(answer.errorMessage()).isEqualTo("unknown resource: " + McpDataResponseTool.UI_URI);
    }

    @Test
    void resourceTemplatesAreAnEmptyList() {
        JsonNode templates = ok(McpSurface.BOT, "resources/templates/list", MAPPER.missingNode())
                .path("resourceTemplates");

        assertThat(templates.isArray()).isTrue();
        assertThat(templates).isEmpty();
    }
}
