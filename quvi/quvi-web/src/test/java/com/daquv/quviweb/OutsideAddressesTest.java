package com.daquv.quviweb;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * boundary — every address web_quvi served that something outside code holds (a mail, a bookmark, an outside system, a probe)
 * still answers on quring-web, and answers what it should: the screen that carries the person to what the link named, the move
 * to its new address, or a sentence saying why it no longer opens — never a bare 404. Asked with no sign-in and with no
 * quvi-data configured, so this is what the address itself answers.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OutsideAddressesTest {

    @LocalServerPort
    private int port;

    private final HttpClient browser = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NEVER).build();

    private HttpResponse<String> send(String method, String path) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        request.method(method, "POST".equals(method) ? HttpRequest.BodyPublishers.ofString("{}") : HttpRequest.BodyPublishers.noBody());
        if ("POST".equals(method)) {
            request.header("Content-Type", "application/json");
        }
        return browser.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void anAddressThatNeedsASignInAnswersTheShellWhichCarriesThePersonThere() throws Exception {
        for (String path : new String[] {
                "/files/rows/tok.en", "/files/workspace/tok.en", "/files/notified/tok.en",
                "/notification-response?t=tok.en", "/link-unavailable?reason=gone",
                "/report", "/report/12", "/admin/inbox/7", "/admin/prospector", "/admin/users", "/semantic-layer", "/voc",
                "/login", "/signup"}) {
            HttpResponse<String> res = send("GET", path);
            assertThat(res.statusCode()).as(path).isEqualTo(200);
            assertThat(res.body()).as(path).contains("<div id=\"root\">");
        }
    }

    @Test
    void anAddressWhoseScreenMovedIsMovedWithItsQuery() throws Exception {
        Map<String, String> moves = new LinkedHashMap<>();
        moves.put("/chat", "/");
        moves.put("/chat/conv-1", "/session/conv-1");
        moves.put("/password-change", "/login");
        moves.put("/second-factor/verify", "/login");
        moves.put("/setup", "/login");
        for (Map.Entry<String, String> move : moves.entrySet()) {
            HttpResponse<String> res = send("GET", move.getKey());
            assertThat(res.statusCode()).as(move.getKey()).isEqualTo(302);
            assertThat(res.headers().firstValue("Location").orElseThrow()).as(move.getKey()).endsWith(move.getValue());
        }
    }

    @Test
    void aHeldAddressThatNoLongerServesSaysWhy() throws Exception {
        HttpResponse<String> report = send("GET", "/custom-report/12/report.html");
        assertThat(report.statusCode()).isEqualTo(410);
        assertThat(report.body()).contains("Reports are apps now");

        // The MCP addresses of the old data surface are not carried over (quring has no MCP address).
        for (String path : new String[] {"/mcp/data", "/mcp/quvibot", "/plugins/quvibot/1.zip"}) {
            assertThat(send("GET", path).statusCode()).as(path).isEqualTo(404);
        }
    }

    @Test
    void aLinkOpenedWhereQuviDataIsNotConfiguredLandsOnTheLinkScreenAsUnreachable() throws Exception {
        HttpResponse<String> res = send("GET", "/files/rows/tok.en?ticket=forged.value.x");
        assertThat(res.statusCode()).isEqualTo(303);
        assertThat(res.headers().firstValue("Location").orElseThrow())
                .startsWith("/link-unavailable?reason=unreachable&errorId=");
    }

    @Test
    void anOutsideSystemsCallbackSaysSoWhenQuviDataIsNotThere() throws Exception {
        HttpResponse<String> res = send("POST", "/approval-callback/req-1");
        assertThat(res.statusCode()).isEqualTo(502);
        assertThat(res.body()).contains("approval decisions");
    }

    @Test
    void theProbesAnswer() throws Exception {
        for (String path : new String[] {"/health/live", "/health/ready"}) {
            assertThat(send("GET", path).statusCode()).as(path).isEqualTo(200);
        }
    }
}
