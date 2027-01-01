package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;

import com.daquv.quvi.entity.AgentCustomContextOwnerType;
import com.daquv.quvi.service.agentcustomcontext.SkillCatalogs.Skill;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Purpose: boundary — Skills 확장 응답의 바이트가 {@code contracts/fixtures/mcp-skills/} 의 파일과 같다. 그 파일은
 * {@code quring-agent} 의 MCP 클라이언트 테스트가 그대로 읽는 응답이라, 이 서버가 wire 를 바꾸면 두 쪽이 같이 깨진다.
 *
 * <p>고치려면 파일을 새 응답으로 바꾼다 — 소비하는 {@code quring-agent} 도 같은 파일로 다시 돈다.
 *
 * Rule: MSF-IC1
 */
class McpSkillsWireFixtureTest {

    private static final ObjectMapper MAPPER = JsonMappers.DEFAULT;
    private static final Path FIXTURES = Path.of("..", "contracts", "fixtures", "mcp-skills");

    private static final List<McpCustomContext.SkillFile> FILES = McpCustomContext.skillFiles(List.of(
            new Skill("Monthly close", "How to read the monthly close",
                    "Use the closing date.\n\nSecond paragraph.", AgentCustomContextOwnerType.UNIVERSE),
            new Skill("월말 결산", null, "마감일을 쓴다.", AgentCustomContextOwnerType.UNIVERSE)));

    private static final JsonNode SERVER_INFO = MAPPER.createObjectNode().put("name", "quvi-data")
            .put("version", "dev");

    @Test
    void skillsListIsTheBytesTheAgentClientIsTestedAgainst() throws IOException {
        assertThat(wire("skills/list", MAPPER.createObjectNode())).isEqualTo(fixture("skills-list.json"));
    }

    @Test
    void resourcesReadIsTheBytesTheAgentClientIsTestedAgainst() throws IOException {
        ObjectNode params = MAPPER.createObjectNode().put("uri", "skill://monthly-close/SKILL.md");

        assertThat(wire("resources/read", params)).isEqualTo(fixture("resources-read.json"));
    }

    private static String wire(String method, JsonNode params) throws IOException {
        McpSkillsResponder.Answer answer = McpSkillsResponder.respond(McpSurface.DATA, method, params, FILES);
        ObjectNode envelope = MAPPER.createObjectNode().put("jsonrpc", "2.0").put("id", 1);
        envelope.set("result", answer.result());
        return MAPPER.writeValueAsString(McpStatelessProtocol.complete(envelope, method, SERVER_INFO).path("result"));
    }

    private static String fixture(String name) throws IOException {
        return Files.readString(FIXTURES.resolve(name)).strip();
    }
}
