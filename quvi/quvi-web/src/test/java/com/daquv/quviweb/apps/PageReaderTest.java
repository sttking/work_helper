package com.daquv.quviweb.apps;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.ResponseEntity;

/**
 * incident — a person asked the voice about an app that stood before them, and it could not read a word of it: only an app written to tell
 * of itself was heard. Every app is served with the reader ahead of its own scripts, whoever made it and whenever, and nothing else of it
 * changes. The same script makes a file of the page, so an app saved before that existed can be given as one.
 *
 * Rule: QAP-C21, QAP-C44
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PageReaderTest {

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private AppBundleStore store;

    @Autowired
    private PageReader reader;

    private String into(String page, String path) {
        return new String(reader.into(page.getBytes(StandardCharsets.UTF_8), path), StandardCharsets.UTF_8);
    }

    @Test
    void everyAppIsServedWithTheReaderAheadOfItsOwnScripts_andItsOtherFilesAsTheyAre() {
        assertThat(store.all()).isNotEmpty();
        for (AppBundle app : store.all()) {
            String page = http.getForObject("/apps-run/" + app.hash() + "/index.html", String.class);
            assertThat(page.indexOf("_screen/reader.js")).as(app.manifest().id()).isPositive();
            assertThat(page.indexOf("<script")).as(app.manifest().id()).isEqualTo(page.indexOf("<script src=\"./_screen/reader.js\">"));
            assertThat(page.replace("<script src=\"./_screen/reader.js\"></script>", ""))
                    .isEqualTo(new String(app.files().get("index.html"), StandardCharsets.UTF_8));
        }
        AppBundle hello = store.all().stream().filter(b -> "hello".equals(b.manifest().id())).findFirst().orElseThrow();
        assertThat(http.getForObject("/apps-run/" + hello.hash() + "/app.js", byte[].class)).isEqualTo(hello.files().get("app.js"));

        ResponseEntity<String> script = http.getForEntity("/apps-run/" + hello.hash() + "/_screen/reader.js", String.class);
        assertThat(script.getStatusCode().value()).isEqualTo(200);
        assertThat(script.getHeaders().getContentType().toString()).startsWith("text/javascript");
        assertThat(script.getBody()).contains("quring-read-page", "quring-page-files", "canvas: false", "%PDF-", "__qvReportLayout", "ExportReportPptx");
        assertThat(script.getHeaders().getFirst("Cache-Control")).as("it changes with the product").isEqualTo("public, max-age=86400");
        assertThat(http.getForEntity("/apps-run/" + "0".repeat(64) + "/_screen/reader.js", String.class).getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void itStandsInTheHeadWhereThereIsOne_andNeverBeforeTheDoctype() {
        String tag = "<script src=\"./_screen/reader.js\"></script>";
        Map<String, String> pages = new LinkedHashMap<>();
        pages.put("<!doctype html><html><HEAD lang=\"ko\"><title>\uac00</title></HEAD></html>", "<!doctype html><html><HEAD lang=\"ko\">" + tag + "<title>\uac00</title></HEAD></html>");
        pages.put("<!DOCTYPE html>\n<header>a</header>", "<!DOCTYPE html>" + tag + "\n<header>a</header>");
        pages.put("<p>only this</p>", tag + "<p>only this</p>");
        pages.forEach((page, served) -> assertThat(into(page, "index.html")).isEqualTo(served));
        assertThat(into("<head>", "a/b/c.html")).isEqualTo("<head><script src=\"../../_screen/reader.js\"></script>");
    }
}
