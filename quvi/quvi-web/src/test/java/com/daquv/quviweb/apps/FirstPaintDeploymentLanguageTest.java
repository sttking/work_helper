package com.daquv.quviweb.apps;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

/** invariant — the deployment's language, the same setting quvi-data reads, is what the first response falls back to. Rule: UX-I16 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "quvi.web.default-language=en")
class FirstPaintDeploymentLanguageTest {

    @Autowired
    TestRestTemplate http;

    @Test
    void theDeploymentLanguageIsWhatTheFallbackUses() {
        assertThat(FirstPaintFilterTest.htmlTag(http.getForObject("/", String.class))).contains("lang=\"en\"");
    }
}
