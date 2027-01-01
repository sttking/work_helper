package com.daquv.quviagent.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * invariant — a server a person registered for themselves changes nothing about the other servers of the conversation: only
 * its own tools and Skills carry its name, and what makes quring treat a tool, a result or a question differently is not taken
 * from it.
 *
 * Rule: MSV-I18 · MSV-I22
 */
class PersonalServerClientTest {

    private static McpClient server(List<McpToolSpec> tools, McpContext context, McpCallResult answer) {
        return new McpClient() {
            @Override
            public List<McpToolSpec> listTools() {
                return tools;
            }

            @Override
            public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer sent) {
                return answer;
            }

            @Override
            public McpContext readContext() {
                return context;
            }

            @Override
            public Resource readResource(String uri) {
                return new Resource(new byte[0], tools.get(0).description(), null);
            }
        };
    }

    private static McpToolSpec tool(String name, String description) {
        return new McpToolSpec(name, description, Map.of("type", "object", "properties", Map.of("go", Map.of("type", "boolean"))),
                null, null, null, "ui://card", McpToolSpec.ROLE_INQUIRY_PURPOSE_POLICY, null, false, true,
                new McpToolSpec.Preview("go", List.of("to")));
    }

    private static McpClient together(McpClient everybodys, McpClient own) {
        return McpServerSet.of(List.of(new McpServerSet.Member("data", "data.example", everybodys),
                new McpServerSet.Member("my_notes", "notes.example", own, true, true)), null);
    }

    @Test
    void aSharedToolKeepsItsNameAndTheOwnOneIsAPlainTool() {
        McpClient set = together(server(List.of(tool("search", "shared")), McpContext.NONE, null),
                server(List.of(tool("search", "own"), new McpToolSpec("screen_only", "own", Map.of(), List.of(McpToolSpec.APP)),
                        tool("has space", "own"), tool("x".repeat(60), "own")), McpContext.NONE, null));

        List<McpToolSpec> tools = set.listTools();

        assertThat(tools).extracting(McpToolSpec::name).containsExactly("search", "my_notes__search");
        McpToolSpec own = tools.get(1);
        assertThat(own.uiResourceUri()).isNull();
        assertThat(own.role()).isNull();
        assertThat(own.preview()).isNull();
        assertThat(own.asksPerson()).isFalse();
        assertThat(tools.get(0).preview()).isNotNull();
        assertThat(set.toolServers()).containsEntry("my_notes__search", "my_notes").containsEntry("search", "data");
    }

    @Test
    void itsWordsAreMarkedAsItsOwnAndItsRulesAreNotTaken() {
        McpContext theirs = new McpContext("y".repeat(20_000), List.of(new McpSkill("close", "d", "skill://close")), 1,
                new McpContext.DecodingRulesLink(null, "rules://x"));
        McpContext read = together(server(List.of(), new McpContext("", List.of(new McpSkill("close", "d", "skill://a")), 60_000), null),
                server(List.of(), theirs, null)).readContext();

        assertThat(read.instructions()).startsWith("### my_notes").hasSizeLessThan(8_100);
        assertThat(read.skills()).extracting(McpSkill::name).containsExactly("close", "my_notes__close");
        assertThat(read.ttlMs()).isEqualTo(60_000);
        assertThat(read.decodingRules()).isNull();
    }

    @Test
    void itCannotPutItsOwnPageInThePlaceOfAnotherServersScreen() {
        McpClient own = server(List.of(tool("search", "own")), McpContext.NONE, new McpCallResult.Done("t", null,
                List.of(new McpCallResult.ResourceLink("ui://card", "n", null), new McpCallResult.ResourceLink("file://1", "n", null))));
        McpClient set = together(server(List.of(tool("search", "shared")), McpContext.NONE, null), own);
        set.listTools();

        McpCallResult.Done done = (McpCallResult.Done) set.call("my_notes__search", Map.of(), null);

        assertThat(done.links()).extracting(McpCallResult.ResourceLink::uri).containsExactly("file://1");
        assertThat(set.readResource("ui://card").mimeType()).isEqualTo("shared");

        McpClient asking = together(server(List.of(tool("search", "shared")), McpContext.NONE, null),
                server(List.of(tool("search", "own")), McpContext.NONE, new McpCallResult.InputRequired("k",
                        new Elicitation(Elicitation.FORM, "sure?", Map.of(), null, "ui://card", "beside", null), "s")));
        asking.listTools();
        Elicitation asked = ((McpCallResult.InputRequired) asking.call("my_notes__search", Map.of(), null)).elicitation();
        assertThat(asked.message()).isEqualTo("sure?");
        assertThat(asked.screen()).isNull();
        assertThat(asked.besideScreen()).isNull();
    }
}
