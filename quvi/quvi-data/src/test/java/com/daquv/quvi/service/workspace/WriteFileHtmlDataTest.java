package com.daquv.quvi.service.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.agent.common.tool.workspace.WriteFileHandler;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Purpose: invariant — 셸로 쓴 .html 에 WriteFile 이 Data Endpoint 의 행을 문서 머리에 끼우고(모델을 거치지 않는다), 질의가 하나라도
 *          돌지 않으면 문서를 바꾸지 않으며, 행 속 글자가 문서를 깨지 못하고, Data Endpoint 가 없는 대화는 endpoints 를 거절한다.
 *          다시 끼워도 스크립트는 하나이고, 개명 전의 인자(queries)와 화면 코드(window.quvi.queries)는 오류 없이 데이터가 빠지는
 *          대신 그대로 읽힌다. endpoints 는 넘긴 endpoint 만 다시 돌려 더하거나 제자리에서 새로 고치고, 넘기지 않은 endpoint 의
 *          값과 순서는 그대로 둔다. Data Endpoint 는 이 대화가 들고 온 권한 속성 아래에서 돌고, 끝나면 그 스레드는 이전 값으로 돌아간다.
 *
 * Rule: MSF-IO8
 */
class WriteFileHtmlDataTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path root;

    private static AgentState state() {
        AgentState s = new AgentState();
        s.agentContext().setUserId("u");
        s.setSessionId("s-1");
        return s;
    }

    private static ObjectNode snapshot(String endpointId, String name) {
        ObjectNode n = JSON.createObjectNode();
        n.put("endpointId", endpointId);
        n.put("rowCount", 1);
        n.put("truncated", false);
        n.putArray("rows").addObject().put("name", name);
        return n;
    }

    private WriteFileHandler<AgentState> handler(WorkspaceHtmlData.EndpointSource source) {
        return new WriteFileHandler<>(SessionWorkspaceService.at(root, 4 * 1024 * 1024, 7), source);
    }

    private Map<?, ?> call(WriteFileHandler<AgentState> h, Map<String, Object> args) throws Exception {
        return JSON.readValue(h.execute(state(), "WriteFile", args), Map.class);
    }

    // 셸(Bash)이 쓴 페이지 — WriteFile 은 이미 있는 페이지에만 끼운다.
    private void page(String name, String html) throws Exception {
        SessionWorkspaceService.at(root, 4 * 1024 * 1024, 7).write("u", "s-1", name, html.getBytes(StandardCharsets.UTF_8));
    }

    private String written(String name) throws Exception {
        return Files.readString(root.resolve("u").resolve("s-1").resolve("outputs").resolve(name));
    }

    private boolean exists(String name) {
        return Files.exists(root.resolve("u").resolve("s-1").resolve("outputs").resolve(name));
    }

    @Test
    void theRowsOfEachEndpointAreEmbeddedInTheHeadBeforeAnyOtherScript() throws Exception {
        page("sales.html", "<!doctype html><html><head><title>t</title><script>var x=1</script></head><body></body></html>");
        Map<?, ?> out = call(handler((u, id, limit, wf) -> snapshot(id, "kim")), Map.of("name", "sales.html",
                "endpoints", List.of("q1")));

        assertThat(out.get("success")).isEqualTo(true);
        String html = written("sales.html");
        assertThat(html).contains("window.quvi=Object.assign(window.quvi||{},{endpoints:{\"q1\":{");
        assertThat(html.indexOf("window.quvi=")).isGreaterThan(html.indexOf("<head>")).isLessThan(html.indexOf("var x=1"));
    }

    @Test
    void rewritingAFileThatAlreadyCarriesTheDataKeepsExactlyOneScript() throws Exception {
        var source = handler((u, id, limit, wf) -> snapshot(id, "kim"));
        page("a.html", "<html><head></head><body>v1</body></html>");
        call(source, Map.of("name", "a.html", "endpoints", List.of("q1")));
        page("a.html", written("a.html").replace("v1", "v2"));

        call(source, Map.of("name", "a.html", "endpoints", List.of("q1")));

        String html = written("a.html");
        assertThat(html.split("<script>window\\.quvi=", -1)).as("끼운 스크립트 수 + 1").hasSize(2);
        assertThat(html).contains("v2").doesNotContain("v1");
    }

    @Test
    void aPageWrittenBeforeTheRenameStillReadsItsDataAfterBeingRewritten() throws Exception {
        String old = "<html><head><script>window.quvi={queries:{\"query-1\":{\"rowCount\":1}},query:function(id){var q=this.queries[id];"
                + "return q?Promise.resolve(q):Promise.reject(new Error('no query '+id));}};</script></head>"
                + "<body><script>var n=window.quvi.queries['query-1'].rowCount</script></body></html>";

        page("a.html", old);
        call(handler((u, id, limit, wf) -> snapshot(id, "kim")),
                Map.of("name", "a.html", "endpoints", List.of("query-1")));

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
    void theOldQueriesArgumentStillEmbedsInsteadOfBeingDroppedSilently() throws Exception {
        page("a.html", "<html><head></head></html>");
        Map<?, ?> out = call(handler((u, id, limit, wf) -> snapshot(id, "kim")), Map.of("name", "a.html",
                "queries", List.of("q1")));

        assertThat(out.get("success")).isEqualTo(true);
        assertThat(written("a.html")).contains("window.quvi=Object.assign(window.quvi||{},{endpoints:{\"q1\":{");
    }

    @Test
    void aDocumentWithoutHeadGetsTheDataFirst_andAHeaderTagIsNotAHead() throws Exception {
        page("a.html", "<header>h</header><p>x</p>");
        call(handler((u, id, limit, wf) -> snapshot(id, "kim")), Map.of("name", "a.html", "endpoints", List.of("q1")));

        assertThat(written("a.html")).startsWith("<script>window.quvi=").contains("<header>h</header>");
    }

    @Test
    void textInTheRowsCannotCloseTheScript() throws Exception {
        page("a.html", "<html><head></head></html>");
        call(handler((u, id, limit, wf) -> snapshot(id, "</script><b>x")), Map.of("name", "a.html",
                "endpoints", List.of("q1")));

        assertThat(written("a.html")).doesNotContain("</script><b>x").contains("\\u003c/script>");
    }

    @Test
    void anEndpointThatDoesNotRunLeavesThePageUnchanged() throws Exception {
        page("a.html", "<html></html>");
        Map<?, ?> out = call(handler((u, id, limit, wf) -> {
            if ("q2".equals(id)) {
                throw new IllegalStateException("table gone");
            }
            return snapshot(id, "kim");
        }), Map.of("name", "a.html", "endpoints", List.of("q1", "q2")));

        assertThat(out.get("success")).isEqualTo(false);
        assertThat(out.toString()).contains("q2").contains("table gone");
        assertThat(written("a.html")).isEqualTo("<html></html>");
    }

    @Test
    void endpointsGoIntoAPageTheShellWrote_notIntoNothing() throws Exception {
        Map<?, ?> out = call(handler((u, id, limit, wf) -> snapshot(id, "kim")), Map.of("name", "a.html", "endpoints", List.of("q1")));

        assertThat(out.get("success")).isEqualTo(false);
        assertThat(out.toString()).contains("Bash");
        assertThat(exists("a.html")).isFalse();
    }

    @Test
    void aConversationWithoutDataEndpointsRefusesEndpoints() throws Exception {
        page("a.html", "<html></html>");
        Map<?, ?> out = call(handler(null), Map.of("name", "a.html", "endpoints", List.of("q1")));

        assertThat(out.get("success")).isEqualTo(false);
        assertThat(written("a.html")).isEqualTo("<html></html>");
    }

    @Test
    void endpointsBelongToHtmlFilesOnly() throws Exception {
        Map<?, ?> out = call(handler((u, id, limit, wf) -> snapshot(id, "kim")),
                Map.of("name", "a.csv", "endpoints", List.of("q1")));

        assertThat(out.get("success")).isEqualTo(false);
    }

    @Test
    void addingEndpointsKeepsTheOthersAndAppendsTheNewOnesAtTheEnd() throws Exception {
        page("a.html", "<html><head></head><body>v1</body></html>");
        call(handler((u, id, limit, wf) -> snapshot(id, "kim")), Map.of("name", "a.html", "endpoints", List.of("q1", "q2")));
        page("a.html", written("a.html").replace("v1", "v2"));

        Map<?, ?> out = call(handler((u, id, limit, wf) -> snapshot(id, "lee")),
                Map.of("name", "a.html", "endpoints", List.of("q3", "q2")));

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
        page("a.html", "<html><head></head><body>v1</body></html>");
        call(handler((u, id, limit, wf) -> snapshot(id, "kim")), Map.of("name", "a.html", "endpoints", List.of("q1")));
        String before = written("a.html");

        Map<?, ?> out = call(handler((u, id, limit, wf) -> {
            throw new IllegalStateException("table gone");
        }), Map.of("name", "a.html", "endpoints", List.of("q2")));

        assertThat(out.get("success")).isEqualTo(false);
        assertThat(written("a.html")).isEqualTo(before);
    }

    @Test
    void theEndpointRerunSeesThePermissionAttributesTheConversationCarriesAndLeavesTheThreadAsItWas() throws Exception {
        RequestAttributes carried = RequestAttributes.of(Map.of("dept", "sales"));
        List<List<String>> seen = new ArrayList<>();
        WorkspaceHtmlData.EndpointSource source = (u, id, limit, wf) -> {
            seen.add(RequestAttributeContext.current().values("dept"));
            return snapshot(id, "kim");
        };
        AgentState state = state();
        state.agentContext().setRequestAttributes(carried);

        page("a.html", "<html><head></head><body>v1</body></html>");
        handler(source).execute(state, "WriteFile", Map.of("name", "a.html", "endpoints", List.of("q1")));
        handler(source).execute(state, "WriteFile", Map.of("name", "a.html", "endpoints", List.of("q1")));

        assertThat(seen).containsExactly(List.of("sales"), List.of("sales"));
        assertThat(RequestAttributeContext.current().isEmpty()).isTrue();
    }

    @Test
    void anHtmlWithoutEndpointsIsLeftToTheShell() throws Exception {
        Map<?, ?> out = call(handler((u, id, limit, wf) -> snapshot(id, "kim")), Map.of("name", "a.html"));

        assertThat(out.get("success")).isEqualTo(false);
        assertThat(out.toString()).contains("Bash");
        assertThat(exists("a.html")).isFalse();
    }
}
