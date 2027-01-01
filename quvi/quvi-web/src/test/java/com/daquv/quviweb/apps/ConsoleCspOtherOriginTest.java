package com.daquv.quviweb.apps;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.ResponseEntity;

/**
 * boundary — with an apps origin set the console frames that origin as well as itself (the Canvas page), tells the screen where the bundles are,
 * and a bundle answers to the console as its framer (the console is another origin than the one serving the bundle).
 *
 * Rule: DEP-D19
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "quvi.apps.origin=https://apps.example.com/")
class ConsoleCspOtherOriginTest {

    @Autowired
    private TestRestTemplate http;

    @Test
    void framesThatOriginBesidesItself() {
        ResponseEntity<String> shell = http.getForEntity("/", String.class);

        assertThat(shell.getHeaders().getFirst("Content-Security-Policy")).isEqualTo(ConsoleCspTest.SHELL_CSP.formatted("'self' https://apps.example.com"));
        assertThat(http.getForObject("/api/apps/host", String.class)).isEqualTo("{\"origin\":\"https://apps.example.com\"}");
    }

    @Test
    void aBundleAdmitsTheConsoleAsItsFramer() {
        ResponseEntity<String> res = http.getForEntity("/apps-run/" + "0".repeat(64) + "/index.html", String.class);

        String csp = res.getHeaders().getFirst("Content-Security-Policy");
        assertThat(csp).startsWith("sandbox allow-scripts;").endsWith("frame-ancestors *").doesNotContain("frame-ancestors 'self'");
        assertThat(csp).doesNotContain("allow-same-origin");
    }
}
