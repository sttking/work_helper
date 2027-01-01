package com.daquv.quviweb;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * boundary — monitoring and the deployment server probe these exact paths (the same shape as quvi and web_quvi), and the built front-end shell is what the jar serves at the root.
 *
 * Rule: SHL-C2, MSF-SC19
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ServedPathsTest {

    @Autowired
    private TestRestTemplate http;

    @Test
    void healthPathsAnswerUp() {
        for (String path : new String[] {"/health", "/health/live", "/health/ready"}) {
            ResponseEntity<String> res = http.getForEntity(path, String.class);
            assertThat(res.getStatusCode()).as(path).isEqualTo(HttpStatus.OK);
            assertThat(res.getBody()).as(path).contains("\"status\":\"UP\"");
        }
    }

    @Test
    void rootServesTheBuiltShell() {
        ResponseEntity<String> res = http.getForEntity("/", String.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).contains("<div id=\"root\">");
    }

    // 2026-12-28: the 1.5 MB bundle went out as it is behind a front that compresses nothing but HTML, to everyone after each deploy.
    @Test
    void theScreensBundleIsSentCompressed() throws Exception {
        String shell = http.getForEntity("/", String.class).getBody();
        Matcher bundle = Pattern.compile("(?:src|href)=\"(/assets/[^\"]+\\.(?:js|css))\"").matcher(shell);
        int seen = 0;
        while (bundle.find()) {
            HttpResponse<byte[]> res = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                    URI.create(http.getRootUri() + bundle.group(1))).header("Accept-Encoding", "gzip").build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            assertThat(res.statusCode()).as(bundle.group(1)).isEqualTo(200);
            assertThat(res.headers().firstValue("Content-Encoding")).as(bundle.group(1)).contains("gzip");
            seen++;
        }
        assertThat(seen).isGreaterThanOrEqualTo(2);
    }

    @Test
    void sessionScreenPathsAreAnsweredWithTheShell() {
        for (String path : new String[] {"/session/conv-1", "/app/hello", "/messages", "/messages/new", "/messages/r-1", "/users", "/new", "/apps", "/apps/market", "/settings", "/servers", "/audit-log", "/custom-context", "/native", "/native/login", "/quvi-bot/secret-card", "/login", "/signup", "/oauth/authorize", "/link-unavailable", "/notification-response", "/report", "/report/12", "/admin/inbox/7", "/admin/inbox/answer", "/admin/prospector", "/semantic-layer", "/voc"}) {
            ResponseEntity<String> res = http.getForEntity(path, String.class);
            assertThat(res.getStatusCode()).as(path).isEqualTo(HttpStatus.OK);
            assertThat(res.getBody()).as(path).contains("<div id=\"root\">");
        }
    }

    @Test
    void theOldReportFileAddressAnswersGoneWithASentence() {
        ResponseEntity<String> res = http.getForEntity("/custom-report/12/report.html", String.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.GONE);
        assertThat(res.getBody()).contains("Reports are apps now");
    }

    // Notification links and bookmarks already sent out carry the old paths.
    @Test
    void theOldScreenPathsMoveToTheNewOnesWithTheirQuery() throws Exception {
        HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        Map<String, String> moves = Map.ofEntries(
                Map.entry("/c", "/"),
                Map.entry("/c?q=sales%20by%20region", "/?q=sales%20by%20region"),
                Map.entry("/c/conv-1", "/session/conv-1"),
                Map.entry("/c/a%20b", "/session/a%20b"),
                Map.entry("/a/hello", "/app/hello"),
                Map.entry("/chat", "/"),
                Map.entry("/chat/conv-1", "/session/conv-1"),
                Map.entry("/chat/conv-1?q=x", "/session/conv-1?q=x"),
                Map.entry("/password-change", "/login"),
                Map.entry("/second-factor/verify", "/login"),
                Map.entry("/setup", "/login"),
                Map.entry("/admin/issues/answer", "/admin/inbox/answer"),
                Map.entry("/admin/issues/42?x=1", "/admin/inbox/42?x=1"));
        for (Map.Entry<String, String> move : moves.entrySet()) {
            HttpResponse<Void> res = client.send(HttpRequest.newBuilder(URI.create(http.getRootUri() + move.getKey())).GET().build(),
                    HttpResponse.BodyHandlers.discarding());
            assertThat(res.statusCode()).as(move.getKey()).isEqualTo(302);
            assertThat(URI.create(http.getRootUri()).resolve(res.headers().firstValue("Location").orElseThrow()).toString())
                    .as(move.getKey()).isEqualTo(http.getRootUri() + move.getValue());
        }
    }
}
