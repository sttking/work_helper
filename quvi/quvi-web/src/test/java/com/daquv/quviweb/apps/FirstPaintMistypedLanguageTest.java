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

/** boundary — a mistyped deployment language does not stop the screen; the page comes up in the default language. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "quvi.web.default-language=fr")
class FirstPaintMistypedLanguageTest {

    @Autowired
    TestRestTemplate http;

    @Test
    void thePageStillComesUpInTheDefaultLanguage() {
        assertThat(FirstPaintFilterTest.htmlTag(http.getForObject("/", String.class))).contains("lang=\"ko\"");
    }
}
