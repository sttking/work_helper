package com.daquv.quviweb.apps;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

/**
 * invariant — an app bundle always leaves the server sandboxed: opened directly it still gets an opaque origin, can run
 * only its own scripts, and can reach nothing. Losing {@code sandbox}, or adding {@code allow-same-origin}, fails the build.
 *
 * Rule: DEP-D19
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AppBundleHeadersTest {

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private AppBundleStore store;

    private String helloUrl(String file) {
        return "/apps-run/" + store.all().stream().filter(b -> "hello".equals(b.manifest().id())).findFirst().orElseThrow().hash() + "/" + file;
    }

    @Test
    void aBundleFileCarriesTheWholeHeaderSet() {
        ResponseEntity<String> res = http.getForEntity(helloUrl("index.html"), String.class);

        assertThat(res.getStatusCode().value()).isEqualTo(200);
        HttpHeaders h = res.getHeaders();
        List<String> csp = directives(h.getFirst("Content-Security-Policy"));
        assertThat(csp).containsExactly(
                "sandbox allow-scripts",
                "default-src 'none'",
                "script-src 'self'",
                "style-src 'self' 'unsafe-inline'",
                "img-src 'self' data:",
                "font-src 'self'",
                "connect-src 'none'",
                "frame-src 'none'",
                "worker-src 'none'",
                "form-action 'none'",
                "base-uri 'none'",
                "frame-ancestors 'self'");
        assertThat(h.getFirst("Content-Security-Policy")).doesNotContain("allow-same-origin").doesNotContain("unsafe-eval");
        assertThat(csp.stream().filter(d -> d.startsWith("script-src")).toList()).containsExactly("script-src 'self'");
        assertThat(h.getFirst("Permissions-Policy")).isEqualTo("camera=(), microphone=(), geolocation=(), clipboard-read=(), payment=(), usb=()");
        assertThat(h.getFirst("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(h.getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(h.getFirst("Access-Control-Allow-Origin")).isEqualTo("*");
        assertThat(h.getFirst("Cache-Control")).isEqualTo("public, max-age=31536000, immutable");
    }

    @Test
    void anAnswerThatIsNotAFileIsSandboxedToo() {
        for (String path : new String[] {"/apps-run/", "/apps-run/nothing", "/apps-run/" + "0".repeat(64) + "/index.html", helloUrl("missing.js")}) {
            ResponseEntity<String> res = http.getForEntity(path, String.class);
            assertThat(res.getStatusCode().value()).as(path).isEqualTo(404);
            assertThat(res.getHeaders().getFirst("Content-Security-Policy")).as(path).startsWith("sandbox allow-scripts;");
            assertThat(res.getHeaders().getFirst("Cache-Control")).as(path).isEqualTo("no-store");
        }
        ResponseEntity<String> post = http.exchange(helloUrl("index.html"), HttpMethod.POST, null, String.class);
        assertThat(post.getStatusCode().value()).isEqualTo(405);
        assertThat(post.getHeaders().getFirst("Content-Security-Policy")).startsWith("sandbox allow-scripts;");
    }

    @Test
    void scriptsAreServedAsJavaScript() {
        ResponseEntity<String> res = http.getForEntity(helloUrl("app.js"), String.class);

        assertThat(res.getHeaders().getContentType().toString()).startsWith("text/javascript");
    }

    private static List<String> directives(String csp) {
        return Arrays.stream(csp.split(";")).map(String::trim).toList();
    }
}
