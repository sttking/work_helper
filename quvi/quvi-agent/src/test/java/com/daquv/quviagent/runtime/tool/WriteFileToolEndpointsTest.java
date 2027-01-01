package com.daquv.quviagent.runtime.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.llm.dto.ToolCall;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.mcp.McpClientException;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.WorkspaceHtmlData;

/**
 * invariant — 셸로 쓴 .html 에 WriteFile 이 Data Endpoint 의 행을 문서 머리에 끼우고(quvi-data 의 CallDataEndpoint 에서 받은 가린 값
 * 그대로, 모델을 거치지 않는다), endpoint 가 하나라도 돌지 않으면 문서를 바꾸지 않으며, 행 속 글자가 문서를 깨지 못하고, quvi
 * 가 없는 대화는 endpoints 를 거절한다. 다시 끼워도 스크립트는 하나이고, 개명 전의 화면 코드(window.quvi.queries)는 그대로
 * 읽히고 개명 전의 인자(queries)는 지금 이름을 말하며 거절된다. endpoints 는 넘긴 endpoint 만 다시 돌려 더하거나 제자리에서 새로 고치고, 넘기지
 * 않은 endpoint 의 값과 순서는 그대로 둔다. 데이터를 바꾸는 endpoint 는 부르면 그 쓰기가 돌므로 부르지 않고, 그것을 가려낼
 * Data Endpoint 목록을 읽지 못하면 어떤 endpoint 도 부르지 않는다.
 *
 * Rule: MSF-IO8
 */
class WriteFileToolEndpointsTest {

    private static final String USER = "u";
    private static final String SESSION = "s-1";

    @TempDir
    Path root;

    // 목록의 기본 답은 바꾸는 endpoint 가 없는 것 — 읽기 endpoint 의 테스트가 가려내기를 지나간다.
    private final QuviDataStub mcp = new QuviDataStub().on(DataToolShapes.LIST, args -> "{\"endpoints\":[]}");

    private SessionWorkspaceService ws() {
        return SessionWorkspaceService.at(root, 4 * 1024 * 1024, 7);
    }

    private static String snapshot(String endpointId, String name) {
        return "{\"endpointId\":\"" + endpointId + "\",\"rowCount\":1,\"truncated\":false,\"rows\":[{\"name\":"
                + JsonMappers.DEFAULT.valueToTree(name) + "}]}";
    }

    /** 부른 endpoint 마다 {@code name} 한 행을 낸다. */
    private WriteFileToolEndpointsTest endpointsAnswer(String name) {
        mcp.on(DataToolShapes.ROWS, args -> snapshot(String.valueOf(args.get("endpointId")), name));
        return this;
    }

    private WriteFileTool tool(Set<String> offered) {
        return new WriteFileTool(ws(), USER, SESSION,
                WriteFileTool.DataAccess.of(new Relay().gate(USER, SESSION, mcp), DataToolShapes.specs(offered.toArray(String[]::new)), n -> false, 1000));
    }

    private WriteFileTool tool() {
        return tool(Set.of(DataToolShapes.ROWS, DataToolShapes.LIST));
    }

    private static Map<?, ?> call(WriteFileTool tool, Map<String, Object> args) throws Exception {
        String result = tool.execute(new WorkflowControl("wf-1", e -> { }), "c", WriteFileTool.NAME, args);
        return JsonMappers.DEFAULT.readValue(result, Map.class);
    }

    // 셸(Bash)이 쓴 페이지 — WriteFile 은 이미 있는 페이지에만 끼운다.
    private void page(String name, String html) throws Exception {
        ws().write(USER, SESSION, name, html.getBytes(StandardCharsets.UTF_8));
    }

    private String written(String name) throws Exception {
        return Files.readString(root.resolve(USER).resolve(SESSION).resolve("outputs").resolve(name));
    }

    private boolean exists(String name) {
        return Files.exists(root.resolve(USER).resolve(SESSION).resolve("outputs").resolve(name));
    }

    @Test
    void theRowsOfEachEndpointAreEmbeddedInTheHeadBeforeAnyOtherScript() throws Exception {
        endpointsAnswer("kim");
        page("sales.html", "<!doctype html><html><head><title>t</title><script>var x=1</script></head><body></body></html>");

        Map<?, ?> out = call(tool(), Map.of("name", "sales.html", "endpoints", List.of("q1")));

        assertThat(out.get("success")).isEqualTo(true);
        String html = written("sales.html");
        assertThat(html).contains("window.quvi=Object.assign(window.quvi||{},{endpoints:{\"q1\":{");
        assertThat(html.indexOf("window.quvi=")).isGreaterThan(html.indexOf("<head>")).isLessThan(html.indexOf("var x=1"));
        Map<?, ?> summary = (Map<?, ?>) ((Map<?, ?>) ((Map<?, ?>) out.get("data")).get("endpoints")).get("q1");
        assertThat(summary.get("rowCount")).isEqualTo(1);
        assertThat(summary.get("truncated")).isEqualTo(false);
    }

    @Test
    void anEndpointIsCalledWithItsIdAndTheRowLimitOnlyWhenOneIsGiven() throws Exception {
        endpointsAnswer("kim");
        page("a.html", "<html><head></head></html>");

        call(tool(), Map.of("name", "a.html", "endpoints", List.of("q1")));
        call(tool(), Map.of("name", "a.html", "endpoints", List.of("q2"), "limit", 5));

        assertThat(mcp.callsOf(DataToolShapes.ROWS)).extracting(QuviDataStub.Call::arguments)
                .containsExactly(Map.of("endpointId", "q1"), Map.of("endpointId", "q2", "limit", 5));
    }

    @Test
    void rewritingAFileThatAlreadyCarriesTheDataKeepsExactlyOneScript() throws Exception {
        endpointsAnswer("kim");
        page("a.html", "<html><head></head><body>v1</body></html>");
        call(tool(), Map.of("name", "a.html", "endpoints", List.of("q1")));
        page("a.html", written("a.html").replace("v1", "v2"));

        call(tool(), Map.of("name", "a.html", "endpoints", List.of("q1")));

        String html = written("a.html");
        assertThat(html.split("<script>window\\.quvi=", -1)).as("끼운 스크립트 수 + 1").hasSize(2);
        assertThat(html).contains("v2").doesNotContain("v1");
    }

    @Test
    void aPageWrittenBeforeTheRenameStillReadsItsDataAfterBeingRewritten() throws Exception {
        endpointsAnswer("kim");
        String old = "<html><head><script>window.quvi={queries:{\"query-1\":{\"rowCount\":1}},query:function(id){var q=this.queries[id];"
                + "return q?Promise.resolve(q):Promise.reject(new Error('no query '+id));}};</script></head>"
                + "<body><script>var n=window.quvi.queries['query-1'].rowCount</script></body></html>";

        page("a.html", old);
        call(tool(), Map.of("name", "a.html", "endpoints", List.of("query-1")));

        String html = written("a.html");
        assertThat(html).doesNotContain("window.quvi={queries:")
                .contains("window.quvi=Object.assign(window.quvi||{},{endpoints:{\"query-1\"")
                .contains("window.quvi.queries=window.quvi.endpoints").contains("window.quvi.query=window.quvi.endpoint")
                .contains("window.quvi.queries['query-1'].rowCount");
    }

    /** 개명 전에 데이터가 끼워진 문서에 endpoint 하나를 더해도, 주지 않은 옛 endpoint 의 행은 그대로 남는다. */
    @Test
    void mergingIntoAPageFilledBeforeTheRenameKeepsTheEndpointsNotGiven() throws Exception {
        String old = "<html><head><script>window.quvi={queries:{\"query-1\":{\"rowCount\":1}},query:function(id){return null;}};"
                + "</script></head><body></body></html>";

        String merged = WorkspaceHtmlData.merge(old, Map.of("query-2", Map.of("rowCount", 2)));

        assertThat(WorkspaceHtmlData.endpointIdsOf(merged)).containsExactly("query-1", "query-2");
        assertThat(merged).contains("\"query-1\":{\"rowCount\":1}");
    }

    @Test
    void theFormerQueriesArgumentIsRefusedByTheRightNameAndThePageStaysAsItWas() throws Exception {
        endpointsAnswer("kim");
        page("a.html", "<html><head></head></html>");
        WriteFileTool.DataAccess data = WriteFileTool.DataAccess.of(new Relay().gate(USER, SESSION, mcp),
                DataToolShapes.specs(DataToolShapes.ROWS, DataToolShapes.LIST), n -> false, 1000);

        String refused = Toolbox.of(List.of(WriteFileTool.definition(data)), new WriteFileTool(ws(), USER, SESSION, data))
                .dispatch(new WorkflowControl("wf-1", e -> { }), ToolCall.builder().id("c").name(WriteFileTool.NAME)
                        .arguments(Map.of("name", "a.html", "queries", List.of("q1"))).build());

        assertThat(refused).contains("INVALID_ARGUMENT").contains("'queries'").contains("endpoints, ");
        assertThat(written("a.html")).isEqualTo("<html><head></head></html>");
        assertThat(mcp.callsOf(DataToolShapes.ROWS)).isEmpty();
    }

    @Test
    void aDocumentWithoutHeadGetsTheDataFirst_andAHeaderTagIsNotAHead() throws Exception {
        endpointsAnswer("kim");
        page("a.html", "<header>h</header><p>x</p>");

        call(tool(), Map.of("name", "a.html", "endpoints", List.of("q1")));

        assertThat(written("a.html")).startsWith("<script>window.quvi=").contains("<header>h</header>");
    }

    @Test
    void textInTheRowsCannotCloseTheScript() throws Exception {
        endpointsAnswer("</script><b>x");
        page("a.html", "<html><head></head></html>");

        call(tool(), Map.of("name", "a.html", "endpoints", List.of("q1")));

        assertThat(written("a.html")).doesNotContain("</script><b>x").contains("\\u003c/script>");
    }

    @Test
    void anEndpointThatDoesNotRunLeavesThePageUnchanged() throws Exception {
        mcp.on(DataToolShapes.ROWS, args -> {
            if ("q2".equals(args.get("endpointId"))) {
                throw QuviDataStub.toolError("table gone", null);
            }
            return snapshot("q1", "kim");
        });
        page("a.html", "<html></html>");

        Map<?, ?> out = call(tool(), Map.of("name", "a.html", "endpoints", List.of("q1", "q2")));

        assertThat(out.get("success")).isEqualTo(false);
        assertThat(out.toString()).contains(ToolResponse.ENDPOINT_FAILED).contains("q2").contains("table gone");
        assertThat(written("a.html")).isEqualTo("<html></html>");
    }

    @Test
    void aDataServerThatCannotBeReachedLeavesThePageUnchanged_asUnavailableNotAsAnEmptyPage() throws Exception {
        mcp.on(DataToolShapes.ROWS, args -> {
            throw new McpClientException("connection refused");
        });
        page("a.html", "<html></html>");

        Map<?, ?> out = call(tool(), Map.of("name", "a.html", "endpoints", List.of("q1")));

        assertThat(out.get("success")).isEqualTo(false);
        assertThat(out.toString()).contains(ToolResponse.MCP_UNAVAILABLE).contains("q1").contains("file was not changed");
        assertThat(written("a.html")).isEqualTo("<html></html>");
    }

    @Test
    void endpointsGoIntoAPageTheShellWrote_notIntoNothing() throws Exception {
        endpointsAnswer("kim");

        Map<?, ?> out = call(tool(), Map.of("name", "a.html", "endpoints", List.of("q1")));

        assertThat(out.get("success")).isEqualTo(false);
        assertThat(out.toString()).contains("Bash");
        assertThat(exists("a.html")).isFalse();
        assertThat(mcp.calls).as("쓸 페이지가 없으면 endpoint 를 돌리지 않는다").isEmpty();
    }

    @Test
    void aConversationWithoutDataEndpointsRefusesEndpoints() throws Exception {
        page("a.html", "<html></html>");

        Map<?, ?> out = call(new WriteFileTool(ws(), USER, SESSION), Map.of("name", "a.html", "endpoints", List.of("q1")));

        assertThat(out.get("success")).isEqualTo(false);
        assertThat(out.toString()).contains(ToolResponse.PRECONDITION_NOT_MET).contains("no Data Endpoint");
        assertThat(written("a.html")).isEqualTo("<html></html>");
        assertThat(mcp.calls).isEmpty();
    }

    @Test
    void aDataServerWithoutTheEndpointToolRefusesEndpointsEvenWhenItHasResultPages() throws Exception {
        page("a.html", "<html></html>");

        Map<?, ?> out = call(tool(Set.of(DataToolShapes.PAGE)), Map.of("name", "a.html", "endpoints", List.of("q1")));

        assertThat(out.get("success")).isEqualTo(false);
        assertThat(out.toString()).contains(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(mcp.calls).isEmpty();
    }

    @Test
    void endpointsBelongToHtmlFilesOnly() throws Exception {
        endpointsAnswer("kim");

        Map<?, ?> out = call(tool(), Map.of("name", "a.csv", "endpoints", List.of("q1")));

        assertThat(out.get("success")).isEqualTo(false);
        assertThat(out.toString()).contains(".html");
    }

    @Test
    void addingEndpointsKeepsTheOthersAndAppendsTheNewOnesAtTheEnd() throws Exception {
        endpointsAnswer("kim");
        page("a.html", "<html><head></head><body>v1</body></html>");
        call(tool(), Map.of("name", "a.html", "endpoints", List.of("q1", "q2")));
        page("a.html", written("a.html").replace("v1", "v2"));

        endpointsAnswer("lee");
        Map<?, ?> out = call(tool(), Map.of("name", "a.html", "endpoints", List.of("q3", "q2")));

        assertThat(out.get("success")).isEqualTo(true);
        String html = written("a.html");
        assertThat(WorkspaceHtmlData.endpointIdsOf(html)).as("기존 순서 뒤에 새 것만 붙는다").containsExactly("q1", "q2", "q3");
        assertThat(html.split("<script>window\\.quvi=", -1)).as("끼운 스크립트 수 + 1").hasSize(2);
        assertThat(html).contains("\"q1\":{\"endpointId\":\"q1\",\"rowCount\":1,\"truncated\":false,\"rows\":[{\"name\":\"kim\"}]}")
                .contains("\"q2\":{\"endpointId\":\"q2\",\"rowCount\":1,\"truncated\":false,\"rows\":[{\"name\":\"lee\"}]}")
                .contains("v2").doesNotContain("v1");
    }

    @Test
    void addingAnEndpointThatDoesNotRunKeepsTheDataAlreadyIn() throws Exception {
        endpointsAnswer("kim");
        page("a.html", "<html><head></head><body>v1</body></html>");
        call(tool(), Map.of("name", "a.html", "endpoints", List.of("q1")));
        String before = written("a.html");

        mcp.on(DataToolShapes.ROWS, args -> {
            throw QuviDataStub.toolError("table gone", null);
        });
        Map<?, ?> out = call(tool(), Map.of("name", "a.html", "endpoints", List.of("q2")));

        assertThat(out.get("success")).isEqualTo(false);
        assertThat(written("a.html")).isEqualTo(before);
    }

    @Test
    void aPageCannotCarryMoreThanTenEndpoints_countingTheOnesAlreadyIn() throws Exception {
        endpointsAnswer("kim");
        page("a.html", "<html><head></head></html>");
        call(tool(), Map.of("name", "a.html", "endpoints", List.of("e1", "e2", "e3", "e4", "e5", "e6", "e7", "e8")));
        String before = written("a.html");
        int calls = mcp.calls.size();

        Map<?, ?> out = call(tool(), Map.of("name", "a.html", "endpoints", List.of("e9", "e10", "e11")));

        assertThat(out.get("success")).isEqualTo(false);
        assertThat(out.toString()).contains("At most 10");
        assertThat(written("a.html")).isEqualTo(before);
        assertThat(mcp.calls).hasSize(calls);
    }

    @Test
    void anHtmlWithoutEndpointsIsLeftToTheShell() throws Exception {
        endpointsAnswer("kim");

        Map<?, ?> out = call(tool(), Map.of("name", "a.html"));

        assertThat(out.get("success")).isEqualTo(false);
        assertThat(out.toString()).contains("Bash");
        assertThat(exists("a.html")).isFalse();
    }

    @Test
    void aSyntaxErrorInTheWrittenPageIsReportedAtItsLine_andACleanPageCarriesNoSuchKey() throws Exception {
        endpointsAnswer("kim");
        page("bad.html", "<html><head></head><body>\n<script>\nvar ok = 1;\nfunction f( { }\n</script></body></html>");
        page("good.html", "<html><head></head><body><script>var ok = 1;</script></body></html>");

        Map<?, ?> bad = (Map<?, ?>) call(tool(), Map.of("name", "bad.html", "endpoints", List.of("q1"))).get("data");
        Map<?, ?> good = (Map<?, ?>) call(tool(), Map.of("name", "good.html", "endpoints", List.of("q1"))).get("data");

        assertThat(bad.get("syntaxErrors")).isInstanceOf(List.class);
        assertThat(((Map<?, ?>) ((List<?>) bad.get("syntaxErrors")).get(0)).get("text")).isEqualTo("function f( { }");
        assertThat(good.containsKey("syntaxErrors")).isFalse();
    }

    @Test
    void anEndpointThatChangesDataIsNeverCalled_soPuttingRowsIntoAFileChangesNoData() throws Exception {
        endpointsAnswer("kim");
        mcp.on(DataToolShapes.LIST, args -> "{\"endpoints\":[{\"endpointId\":\"q1\",\"question\":\"rows\"},"
                + "{\"endpointId\":\"w1\",\"question\":\"fix\",\"write\":{\"state\":\"ACTIVE\"}}]}");
        page("a.html", "<html></html>");

        Map<?, ?> out = call(tool(), Map.of("name", "a.html", "endpoints", List.of("q1", "w1")));

        assertThat(out.get("success")).isEqualTo(false);
        assertThat(out.toString()).contains("w1").contains("changes data");
        assertThat(mcp.callsOf(DataToolShapes.ROWS)).as("바꾸는 endpoint 는 부르지 않는다").isEmpty();
        assertThat(written("a.html")).isEqualTo("<html></html>");
    }

    @Test
    void noEndpointIsCalledWhenTheListCannotBeRead_becauseAnyOfThemMightChangeData() throws Exception {
        endpointsAnswer("kim");
        page("a.html", "<html></html>");

        mcp.on(DataToolShapes.LIST, args -> {
            throw QuviDataStub.toolError("list failed", null);
        });
        Map<?, ?> refused = call(tool(), Map.of("name", "a.html", "endpoints", List.of("q1")));
        mcp.on(DataToolShapes.LIST, args -> {
            throw new McpClientException("connection refused");
        });
        Map<?, ?> unreachable = call(tool(), Map.of("name", "a.html", "endpoints", List.of("q1")));
        mcp.on(DataToolShapes.LIST, args -> "not json");
        Map<?, ?> unreadable = call(tool(), Map.of("name", "a.html", "endpoints", List.of("q1")));
        mcp.on(DataToolShapes.LIST, args -> "{\"items\":[]}");
        Map<?, ?> noList = call(tool(), Map.of("name", "a.html", "endpoints", List.of("q1")));

        assertThat(List.of(refused, unreachable, unreadable, noList)).allSatisfy(out -> {
            assertThat(out.get("success")).isEqualTo(false);
            assertThat(out.toString()).contains("q1").contains("whether it changes data").contains("file was not changed");
        });
        assertThat(mcp.callsOf(DataToolShapes.ROWS)).isEmpty();
        assertThat(written("a.html")).isEqualTo("<html></html>");
    }

    @Test
    void theToolOffersEndpointsAndLimitOnlyWhereTheDataServerBothCallsAndListsEndpoints() {
        ToolGate gate = new Relay().gate(USER, SESSION, mcp);
        WriteFileTool.DataAccess withEndpoints = WriteFileTool.DataAccess.of(gate, DataToolShapes.specs(DataToolShapes.ROWS, DataToolShapes.LIST), n -> false, 1000);
        WriteFileTool.DataAccess withoutAny = WriteFileTool.DataAccess.of(gate, DataToolShapes.specs("AskData"), n -> false, 1000);
        WriteFileTool.DataAccess callOnly = WriteFileTool.DataAccess.of(gate, DataToolShapes.specs(DataToolShapes.ROWS), n -> false, 1000);
        WriteFileTool.DataAccess callDisabled = WriteFileTool.DataAccess.of(gate, DataToolShapes.specs(DataToolShapes.ROWS, DataToolShapes.LIST), DataToolShapes.ROWS::equals, 1000);
        WriteFileTool.DataAccess listDisabled = WriteFileTool.DataAccess.of(gate, DataToolShapes.specs(DataToolShapes.ROWS, DataToolShapes.LIST), DataToolShapes.LIST::equals, 1000);
        WriteFileTool.DataAccess callOnlyWithPages = WriteFileTool.DataAccess.of(gate,
                DataToolShapes.specs(DataToolShapes.ROWS, DataToolShapes.PAGE), n -> false, 1000);

        assertThat(withoutAny).isNull();
        assertThat(callOnly).as("바꾸는 endpoint 를 가려낼 목록이 없으면 endpoints 도 없다").isNull();
        assertThat(callDisabled).as("Group 이 끈 도구는 이 턴에 없다").isNull();
        assertThat(listDisabled).as("Group 이 목록을 끄면 endpoints 도 없다").isNull();
        assertThat(callOnlyWithPages.endpoints()).isFalse();
        assertThat(properties(WriteFileTool.definition(callOnlyWithPages))).doesNotContainKeys("endpoints", "limit");
        assertThat(properties(WriteFileTool.definition(withEndpoints))).containsKeys("endpoints", "limit")
                .doesNotContainKey("placements");
        assertThat(WriteFileTool.definition(withEndpoints).getDescription()).contains("window.quvi.endpoints[endpointId]")
                .contains("syntaxErrors").doesNotContain("use placements", "per placement");
        assertThat(properties(WriteFileTool.definition(null))).doesNotContainKeys("endpoints", "limit", "placements");
        assertThat(WriteFileTool.definition(null).getDescription()).doesNotContain("endpoint", "use placements", "per placement");
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> properties(ToolDefinition definition) {
        return (Map<String, Object>) ((Map<String, Object>) definition.getParameters()).get("properties");
    }
}
