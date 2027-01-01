package com.daquv.quviweb.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * invariant — a Canvas page leaves the console with the one policy the agent gave it: the console's own policy is not added
 * beside it, because two policies are both enforced and the console's would stop the page's own scripts.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CanvasFrameHeadersTest {

    private static final FakeAgent AGENT = start();

    private static FakeAgent start() {
        try {
            return new FakeAgent();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void agent(DynamicPropertyRegistry registry) {
        registry.add("quvi.web.agent-url", AGENT::url);
    }

    @AfterAll
    static void stop() {
        AGENT.close();
    }

    @Autowired
    TestRestTemplate http;

    @Test
    void aCanvasPageCarriesOnlyTheAgentsPolicy() {
        ResponseEntity<String> page = http.getForEntity("/api/canvas-frames/token", String.class);

        assertThat(page.getStatusCode().value()).isEqualTo(200);
        assertThat(page.getHeaders().get("Content-Security-Policy")).containsExactly("sandbox allow-scripts; default-src 'none'");
        assertThat(page.getBody()).contains("run()");
    }
}
