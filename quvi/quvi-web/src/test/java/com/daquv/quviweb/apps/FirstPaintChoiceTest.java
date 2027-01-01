package com.daquv.quviweb.apps;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

/**
 * invariant — a person's own choice, when a source gives one, is what the first response bakes in; a value the shell
 * does not know or a source that fails leaves the deployment's values. A page a browser opens names no one, so the copy of
 * the choice that browser keeps is baked in instead; what the source answers wins over it. A pre-login screen takes no copy:
 * the person signing in may not be the one who left it.
 *
 * Rule: UX-I16
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(FirstPaintChoiceTest.ChoiceFromHeader.class)
class FirstPaintChoiceTest {

    static final String CHOOSES_HEADER = "X-Test-Choice";

    @TestConfiguration
    static class ChoiceFromHeader {
        @Bean
        @Primary
        FirstPaintChoiceSource choiceFromHeader() {
            return request -> {
                String header = request.getHeader(CHOOSES_HEADER);
                if (header == null) {
                    return FirstPaintChoice.NONE;
                }
                if (header.equals("boom")) {
                    throw new IllegalStateException("source down");
                }
                String[] parts = header.split("/");
                return new FirstPaintChoice(parts[0], parts[1]);
            };
        }
    }

    @Autowired
    TestRestTemplate http;

    private String tagFor(String path, String choice) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(CHOOSES_HEADER, choice);
        return FirstPaintFilterTest.htmlTag(http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class).getBody());
    }

    @Test
    void thePersonsChoiceWinsOverTheDeployment() {
        for (String path : new String[] {"/", "/session/conv-1", "/app/hello"}) {
            assertThat(tagFor(path, "en/dark")).as(path).contains("lang=\"en\"").contains("data-theme=\"dark\"");
        }
    }

    @Test
    void aValueTheShellDoesNotKnowFallsBackOnItsOwn() {
        assertThat(tagFor("/", "fr/dark")).contains("lang=\"ko\"").contains("data-theme=\"dark\"");
        assertThat(tagFor("/", "en/sepia")).contains("lang=\"en\"").contains("data-theme=\"light\"");
    }

    private String tagWithKept(String kept, String choice) {
        return tagWithKept("/settings", kept, choice);
    }

    private String tagWithKept(String path, String kept, String choice) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, "other=1; quring_first_paint=" + kept);
        if (choice != null) {
            headers.add(CHOOSES_HEADER, choice);
        }
        return FirstPaintFilterTest.htmlTag(http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class).getBody());
    }

    @Test
    void aPageOpenedWithNoIdentityIsPaintedWithTheCopyThisBrowserKeeps() {
        assertThat(tagWithKept("en.dark", null)).contains("lang=\"en\"").contains("data-theme=\"dark\"");
        assertThat(tagWithKept("en.dark", "ko/light")).contains("lang=\"ko\"").contains("data-theme=\"light\"");
        assertThat(tagWithKept("en.dark", "boom")).contains("lang=\"en\"").contains("data-theme=\"dark\"");
    }

    @Test
    void aPreLoginScreenIsPaintedWithTheDeploymentValuesWhateverThisBrowserKeeps() {
        for (String path : new String[] {"/login", "/signup", "/login?returnTo=%2Fsettings"}) {
            assertThat(tagWithKept(path, "en.dark", null)).as(path).contains("lang=\"ko\"").contains("data-theme=\"light\"");
        }
        for (String path : new String[] {"/", "/session/conv-1", "/messages"}) {
            assertThat(tagWithKept(path, "en.dark", null)).as(path).contains("lang=\"en\"").contains("data-theme=\"dark\"");
        }
    }

    @Test
    void aKeptCopyTheShellDoesNotKnowIsNotWrittenIntoThePage() {
        assertThat(tagWithKept("fr.dark", null)).contains("lang=\"ko\"").contains("data-theme=\"dark\"");
        for (String broken : new String[] {"", "dark", "en.dark.x", "><script>.dark"}) {
            assertThat(tagWithKept(broken, null)).as(broken).contains("lang=\"ko\"").doesNotContain("script");
        }
    }

    @Test
    void aSourceThatFailsLeavesTheDeploymentValues() {
        assertThat(tagFor("/", "boom")).contains("lang=\"ko\"").contains("data-theme=\"light\"");
    }
}
