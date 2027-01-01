package com.daquv.quviagent.runtime.tool.websearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.mcp.Elicitation;
import com.daquv.quviagent.mcp.McpAnswer;
import com.daquv.quviagent.mcp.McpCallResult;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.mcp.McpConsentRequired;
import com.daquv.quviagent.mcp.McpServerSet;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.mcp.PcRouteUnavailable;
import com.daquv.quviagent.mcp.ReusedReads;
import com.daquv.quviagent.relay.Relay;

/**
 * Purpose: boundary — 서버마다 모양이 다른 MCP 검색 도구에서, 질문은 schema 가 정한 그 도구의 질문 인자로 가고, 결과는 JSON 결과
 * 배열이면 그 항목들이, 모양을 모르는 글이면 글 전체가 답이고 그 안의 주소가 출처로 읽히며, 도구의 실패는 검색 실패로, 계정 연결
 * 요구는 — 그 서버가 연결되지 않아 도구 목록에서 빠졌을 때도 — 실패가 아닌 사람의 일로 나간다.
 *
 * Rule: WS-C2, WS-C3, WS-I5, WS-I8
 */
class McpWebSearchBackendTest {

    private static Map<String, Object> schema(Map<String, Object> properties, List<String> required) {
        return Map.of("type", "object", "properties", properties, "required", required);
    }

    private static final Map<String, Object> STRING = Map.of("type", "string");
    private static final Map<String, Object> NUMBER = Map.of("type", "integer");

    @Test
    void theQuestionGoesToTheArgumentTheSchemaNames() {
        assertThat(McpWebSearchBackend.queryArgument(schema(Map.of("query", STRING, "limit", NUMBER), List.of())))
                .isEqualTo("query");
        assertThat(McpWebSearchBackend.queryArgument(schema(Map.of("keywords", STRING, "limit", NUMBER), List.of())))
                .isEqualTo("keywords");
        assertThat(McpWebSearchBackend.queryArgument(
                schema(Map.of("keywords", STRING, "locale", STRING), List.of("keywords")))).isEqualTo("keywords");
        assertThat(McpWebSearchBackend.queryArgument(schema(Map.of("a", STRING, "b", STRING), List.of()))).isNull();
        assertThat(McpWebSearchBackend.queryArgument(Map.of("type", "object"))).isNull();
    }

    @Test
    void aJsonResultArrayGivesTheSources() {
        WebSearchBackend.Result r = McpWebSearchBackend.parse("""
                {"answer":"316L limits carbon to 0.03%.",
                 "results":[{"title":"Stainless grades","url":"https://a.example/316l","content":"316L is ..."},
                            {"title":"no address"}]}
                """);
        assertThat(r.answer()).isEqualTo("316L limits carbon to 0.03%.");
        assertThat(r.sources()).containsExactly(
                new WebSearchBackend.Source("Stainless grades", "https://a.example/316l", "316L is ..."));

        WebSearchBackend.Result nested = McpWebSearchBackend.parse("""
                {"web":{"results":[{"name":"B","link":"https://b.example","description":"d"}]}}
                """);
        assertThat(nested.answer()).isNull();
        assertThat(nested.sources()).containsExactly(new WebSearchBackend.Source("B", "https://b.example", "d"));

        WebSearchBackend.Result bare = McpWebSearchBackend.parse("""
                [{"id":"doc-1","title":"C","url":"https://c.example"}]
                """);
        assertThat(bare.sources()).extracting(WebSearchBackend.Source::url).containsExactly("https://c.example");
    }

    @Test
    void anUnknownShapeIsTheAnswerAndItsAddressesAreTheSources() {
        WebSearchBackend.Result r = McpWebSearchBackend.parse("""
                Title: Steel price index
                URL: https://d.example/index.
                See also [weekly report](https://e.example/weekly) and https://d.example/index
                """);
        assertThat(r.answer()).startsWith("Title: Steel price index");
        assertThat(r.sources()).extracting(WebSearchBackend.Source::url)
                .containsExactly("https://e.example/weekly", "https://d.example/index");
        assertThat(r.sources().get(0).title()).isEqualTo("weekly report");

        WebSearchBackend.Result nothing = McpWebSearchBackend.parse("No results.");
        assertThat(nothing.sources()).isEmpty();

        String noAddressedEntry = """
                {"answer":"Steel rose 3%.","results":[{"title":"no address"}],"note":"see https://g.example/steel"}""";
        WebSearchBackend.Result json = McpWebSearchBackend.parse(noAddressedEntry);
        assertThat(json.answer()).isEqualTo(noAddressedEntry);
        assertThat(json.sources()).extracting(WebSearchBackend.Source::url).containsExactly("https://g.example/steel");
    }

    private static McpClient server(String tool, Map<String, Object> schema,
                                    Function<Map<String, Object>, McpCallResult> answer) {
        return new McpClient() {
            public List<McpToolSpec> listTools() {
                return List.of(new McpToolSpec(tool, "d", schema));
            }

            public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer reply) {
                if (reply != null) {
                    return new McpCallResult.Done("");
                }
                return answer.apply(arguments);
            }
        };
    }

    private static WebSearchBackend backend(McpClient client, String tool) {
        return new McpWebSearchBackend(new Relay().gate("user1", "conv-1", client), "workflow-1", tool);
    }

    @Test
    void aToolFailureIsASearchFailureButAnAccountLinkIsNot() {
        McpClient failing = server("web", schema(Map.of("query", STRING), List.of()), a -> {
            throw new McpClientException("MCP tool 실행 오류: rate limited", null, true, "rate limited");
        });
        assertThatThrownBy(() -> backend(failing, "web").search("steel price"))
                .isInstanceOf(WebSearchBackend.WebSearchException.class).hasMessageContaining("rate limited");

        McpClient link = server("web", schema(Map.of("query", STRING), List.of()), a -> new McpCallResult.InputRequired(
                "link", new Elicitation(Elicitation.URL, "Link your search account first.", Map.of()), "s1"));
        assertThatThrownBy(() -> backend(link, "web").search("steel price"))
                .isInstanceOf(WebSearchBackend.UserActionRequired.class)
                .hasMessage("Link your search account first.");

        McpClient other = server("other", schema(Map.of("query", STRING), List.of()), a -> new McpCallResult.Done("x"));
        assertThatThrownBy(() -> backend(other, "web").search("steel price"))
                .isInstanceOf(WebSearchBackend.WebSearchException.class).hasMessageContaining("not available");
    }

    private static McpServerSet.Member linked(String name, String tool) {
        return new McpServerSet.Member(name, name + ".example",
                server(tool, schema(Map.of("query", STRING), List.of()), a -> new McpCallResult.Done("x")));
    }

    private static McpServerSet.Member unlinked(String name) {
        return new McpServerSet.Member(name, name + ".example", new McpClient() {
            public List<McpToolSpec> listTools() {
                throw new McpConsentRequired(name, "https://quvi.example/link/" + name);
            }

            public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer reply) {
                throw new McpConsentRequired(name, "https://quvi.example/link/" + name);
            }
        });
    }

    private static McpClient failing(McpClientException why) {
        return new McpClient() {
            public List<McpToolSpec> listTools() {
                throw why;
            }

            public McpCallResult call(String toolName, Map<String, Object> arguments, McpAnswer reply) {
                throw why;
            }
        };
    }

    private static WebSearchBackend attached(String tool, McpServerSet.Member... members) {
        return backend(McpServerSet.of(List.of(members), null), tool);
    }

    @Test
    void aSearchToolMissingBecauseItsServerIsNotLinkedAsksForTheLink() {
        assertThatThrownBy(() -> attached("web", linked("data", "AskData"), unlinked("finder")).search("steel price"))
                .isInstanceOf(WebSearchBackend.UserActionRequired.class)
                .hasMessageContaining("https://quvi.example/link/finder");
        assertThatThrownBy(() -> attached("web", unlinked("finder")).search("steel price"))
                .isInstanceOf(WebSearchBackend.UserActionRequired.class)
                .hasMessageContaining("https://quvi.example/link/finder");
    }

    @Test
    void aNameThatCarriesItsServerAsksOnlyForThatServersLink() {
        assertThatThrownBy(() -> attached("finder__web", linked("data", "web"), unlinked("mail"), unlinked("finder"))
                .search("steel price"))
                .isInstanceOf(WebSearchBackend.UserActionRequired.class)
                .hasMessageContaining("https://quvi.example/link/finder")
                .hasMessageNotContaining("https://quvi.example/link/mail");
        assertThatThrownBy(() -> attached("data__gone", linked("data", "AskData"), unlinked("mail")).search("steel price"))
                .isInstanceOf(WebSearchBackend.WebSearchException.class)
                .isNotInstanceOf(WebSearchBackend.UserActionRequired.class).hasMessageContaining("not available");
    }

    @Test
    void aNamedServerThatCannotListItsToolsIsAFailedSearchNotAnotherServersLink() {
        List<McpServerSet.Member> away = List.of(
                new McpServerSet.Member("finder", "finder.example", failing(new McpClientException("down"))),
                McpServerSet.Member.viaPc("finder", "finder.example",
                        failing(new PcRouteUnavailable(PcRouteUnavailable.Reason.NOT_LINKED))));
        for (McpServerSet.Member finder : away) {
            List<McpServerSet.Member> members = List.of(linked("data", "AskData"), finder, unlinked("mail"));
            for (McpClient client : List.of(McpServerSet.of(members, null),
                    ReusedReads.of(members, new McpServerSet.LastLists(), Clock.systemUTC()))) {
                assertThatThrownBy(() -> backend(client, "finder__web").search("steel price"))
                        .isInstanceOf(WebSearchBackend.WebSearchException.class)
                        .isNotInstanceOf(WebSearchBackend.UserActionRequired.class).hasMessageContaining("not available");
            }
        }
    }

    @Test
    void theQuestionIsSentUnderTheChosenArgument() throws Exception {
        Map<String, Object> sent = new HashMap<>();
        McpClient client = server("web", schema(Map.of("keywords", STRING), List.of()), a -> {
            sent.putAll(a);
            return new McpCallResult.Done("[{\"title\":\"T\",\"url\":\"https://f.example\"}]");
        });
        assertThat(backend(client, "web").search("steel price").sources())
                .extracting(WebSearchBackend.Source::url).containsExactly("https://f.example");
        assertThat(sent).isEqualTo(Map.of("keywords", "steel price"));
    }
}
