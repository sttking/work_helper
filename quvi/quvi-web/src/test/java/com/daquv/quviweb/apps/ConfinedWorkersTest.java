package com.daquv.quviweb.apps;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;

/**
 * invariant — a worker that reads somebody's file runs without an origin and without a network, and is the only thing that may
 * run WebAssembly: the console's own policy stays as strict as it was.
 *
 * Rule: DEP-D19, CNM-I27
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ConfinedWorkersTest {

    @Autowired
    private TestRestTemplate http;

    private String policyOf(String path) {
        return http.getForEntity(path, String.class).getHeaders().getFirst("Content-Security-Policy");
    }

    @Test
    void aWorkerIsShutInAndTheConsoleIsNotOpened() {
        assertThat(policyOf("/workers/any-00000000.js"))
                .isEqualTo("sandbox allow-scripts; default-src 'none'; script-src 'wasm-unsafe-eval'");
        assertThat(policyOf("/")).doesNotContain("wasm-unsafe-eval").contains("script-src 'self';");
        assertThat(policyOf("/assets/workers/any.js")).doesNotContain("wasm-unsafe-eval");
    }
}
