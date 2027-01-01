package com.daquv.quviweb.apps;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** invariant — whatever spelling of its address the server answers, a bundle file is never served outside its sandbox and a worker
 * never outside its own policy.
 *
 * Rule: DEP-D19
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PathSpellingHeadersTest {

    @LocalServerPort
    private int port;
    @Autowired
    private AppBundleStore store;

    private final HttpClient http = HttpClient.newHttpClient();

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static String policy(HttpResponse<String> r) {
        return String.join(" | ", r.headers().allValues("Content-Security-Policy"));
    }

    @Test
    void aBundleIsSandboxedUnderEverySpelling() throws Exception {
        String hash = store.all().get(0).hash();
        for (String path : new String[] {"/apps-run;" + hash + "/index.html", "//apps-run/" + hash + "/index.html",
                "/x/../apps-run/" + hash + "/index.html", "/apps-run/./" + hash + "/index.html",
                "/%2561pps-run/" + hash + "/index.html"}) {
            HttpResponse<String> r = get(path);
            assertThat(r.statusCode() != 200 || policy(r).startsWith("sandbox allow-scripts;")
                    || r.body().contains("<div id=\"root\">")).as(path + " " + r.statusCode() + " " + policy(r)).isTrue();
        }
        for (String path : new String[] {"/apps-run/" + hash + "/index.html", "/%61pps-run/" + hash + "/index.html",
                "/apps-run;x=1/" + hash + "/index.html", "/apps-run/" + hash + ";x=1/index%2Ehtml"}) {
            HttpResponse<String> r = get(path);
            assertThat(r.statusCode()).as(path).isEqualTo(200);
            assertThat(policy(r)).as(path).startsWith("sandbox allow-scripts;").doesNotContain("|");
        }
    }

    @Test
    void aWorkerPathKeepsTheWorkerPolicy() throws Exception {
        for (String path : new String[] {"/workers/any-00000000.js", "/%77orkers/any-00000000.js", "/workers;x=1/any-00000000.js",
                "//workers/any-00000000.js", "/x/../workers/any-00000000.js"}) {
            assertThat(policy(get(path))).as(path).startsWith("sandbox allow-scripts; default-src 'none'");
        }
    }
}
