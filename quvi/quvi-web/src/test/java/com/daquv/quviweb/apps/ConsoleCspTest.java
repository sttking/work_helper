package com.daquv.quviweb.apps;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.ResponseEntity;

/**
 * invariant — the console may frame its own origin (apps, the Canvas page) and nothing else: {@code frame-src} is the one directive that opens, and
 * the script, connect and ancestor rules stay as strict as they were.
 *
 * Rule: DEP-D19
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ConsoleCspTest {

    static final String SHELL_CSP = "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' blob: data: https:; "
            + "media-src 'self' blob:; font-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; frame-src %s; object-src 'none'; base-uri 'self'; form-action 'self'";

    @Autowired
    private TestRestTemplate http;

    @Test
    void framesOnlyItself() {
        ResponseEntity<String> shell = http.getForEntity("/", String.class);

        assertThat(shell.getHeaders().getFirst("Content-Security-Policy")).isEqualTo(SHELL_CSP.formatted("'self'"));
        assertThat(http.getForEntity("/api/apps", String.class).getHeaders().getFirst("Content-Security-Policy"))
                .isEqualTo(SHELL_CSP.formatted("'self'"));
    }

    @Test
    void aScreenPathAnswersWithTheShell() {
        ResponseEntity<String> res = http.getForEntity("/a/hello", String.class);

        assertThat(res.getStatusCode().value()).isEqualTo(200);
        assertThat(res.getBody()).contains("<div id=\"root\">");
        assertThat(res.getHeaders().getFirst("Content-Security-Policy")).contains("frame-src 'self'");
    }
}
