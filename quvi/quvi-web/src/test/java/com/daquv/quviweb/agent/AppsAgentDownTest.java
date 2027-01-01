package com.daquv.quviweb.agent;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

/** incident — an agent that cannot be reached must not take the product's own apps off the list: they are listed alone, and a bundle only the agent has is a 502 that is not kept. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "quvi.web.agent-url=http://127.0.0.1:1")
class AppsAgentDownTest {

    @Autowired
    TestRestTemplate http;

    @Test
    void theProductsAppsAreStillListed() {
        HttpHeaders headers = new HttpHeaders();
        headers.add("Authorization", "Bearer person-1");

        ResponseEntity<String> list = http.exchange("/api/apps", HttpMethod.GET, new HttpEntity<>(headers), String.class);

        assertThat(list.getStatusCode().value()).isEqualTo(200);
        assertThat(list.getBody()).contains("\"id\":\"hello\"");
    }

    @Test
    void aBundleOnlyTheAgentHasIs502NotKept() {
        ResponseEntity<String> res = http.getForEntity("/apps-run/" + "e".repeat(64) + "/index.html", String.class);

        assertThat(res.getStatusCode().value()).isEqualTo(502);
        assertThat(res.getHeaders().getFirst("Cache-Control")).isEqualTo("no-store");
        assertThat(res.getHeaders().getFirst("Content-Security-Policy")).startsWith("sandbox allow-scripts;");
    }
}
