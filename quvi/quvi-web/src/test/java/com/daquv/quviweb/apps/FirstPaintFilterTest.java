package com.daquv.quviweb.apps;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

/**
 * invariant — the shell's first response already carries the screen language and the theme in {@code <html>}, falling
 * back to the deployment's language and light when no choice is known, with no inline script.
 *
 * Rule: UX-I16
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class FirstPaintFilterTest {

    @Autowired
    TestRestTemplate http;

    @Test
    void everyShellPathFallsBackToTheDeploymentLanguageAndLight() {
        for (String path : new String[] {"/", "/index.html", "/session/conv-1", "/app/hello", "/new", "/apps", "/apps/market"}) {
            ResponseEntity<String> res = http.getForEntity(path, String.class);
            assertThat(htmlTag(res.getBody())).as(path).contains("lang=\"ko\"").contains("data-theme=\"light\"");
            assertThat(res.getBody()).as(path).contains("<div id=\"root\">");
        }
    }

    @Test
    void theShellHasNoInlineScriptAndKeepsTheScriptPolicy() {
        ResponseEntity<String> res = http.getForEntity("/", String.class);

        assertThat(res.getBody()).doesNotContainPattern("<script(?![^>]*\\ssrc=)[^>]*>");
        assertThat(res.getHeaders().getFirst("Content-Security-Policy")).contains("script-src 'self'");
    }

    @Test
    void theLanguageAndThemeAreWrittenOnceEach() {
        String tag = htmlTag(http.getForObject("/", String.class));

        assertThat(tag.split("lang=", -1)).hasSize(2);
        assertThat(tag.split("data-theme=", -1)).hasSize(2);
    }

    @Test
    void aPersonalPageIsNeverStoredOrRevalidated() {
        ResponseEntity<String> first = http.getForEntity("/", String.class);
        HttpHeaders conditional = new HttpHeaders();
        conditional.setIfModifiedSince(System.currentTimeMillis() + 3_600_000L);
        ResponseEntity<String> again = http.exchange("/", HttpMethod.GET, new HttpEntity<>(conditional), String.class);

        assertThat(first.getHeaders().getCacheControl()).isEqualTo("private, no-cache");
        assertThat(first.getHeaders().getLastModified()).isEqualTo(-1);
        assertThat(again.getStatusCode().value()).isEqualTo(200);
        assertThat(htmlTag(again.getBody())).contains("data-theme=\"light\"");
    }

    @Test
    void aScriptAssetIsServedAsItIs() {
        String shell = http.getForObject("/", String.class);
        String asset = shell.replaceAll("(?s).*<script[^>]*\\ssrc=\"([^\"]+)\".*", "$1");

        ResponseEntity<String> res = http.getForEntity(asset, String.class);

        assertThat(res.getStatusCode().value()).isEqualTo(200);
        assertThat(res.getHeaders().getCacheControl()).isNotEqualTo("private, no-cache");
    }

    @Test
    void bakingReplacesTheValuesAlreadyInTheTag() {
        assertThat(FirstPaintFilter.bake("<!doctype html>\n<html lang=\"ko\" data-theme='dark' class=\"x\"><head>", "en", "light"))
                .isEqualTo("<!doctype html>\n<html class=\"x\" lang=\"en\" data-theme=\"light\"><head>");
        assertThat(FirstPaintFilter.bake("<HTML><body>", "ko", "dark")).isEqualTo("<html lang=\"ko\" data-theme=\"dark\"><body>"
                .replace("<html", "<HTML"));
    }

    @Test
    void aPaletteIsWrittenBesideTheLightOrDarkItLiesOn() {
        assertThat(FirstPaintFilter.bake("<html data-palette=\"nord\">", "en", "solarized-light"))
                .isEqualTo("<html lang=\"en\" data-theme=\"light\" data-palette=\"solarized-light\">");
        assertThat(FirstPaintFilter.bake("<html data-palette=\"nord\">", "en", "dark"))
                .isEqualTo("<html lang=\"en\" data-theme=\"dark\">");
    }

    static String htmlTag(String body) {
        int start = body.toLowerCase().indexOf("<html");
        return body.substring(start, body.indexOf('>', start) + 1);
    }

}
