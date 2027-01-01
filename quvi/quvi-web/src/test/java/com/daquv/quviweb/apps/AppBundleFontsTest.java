package com.daquv.quviweb.apps;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.ResponseEntity;

/**
 * invariant — the fonts the product ships under the SIL Open Font License reach every app that exists, at an address inside
 * its own, with their license texts and no more than those files; every font file the shared font stylesheet names is
 * served; an app that does not exist gets none.
 *
 * Rule: QAP-C14
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AppBundleFontsTest {

    @Autowired
    private TestRestTemplate http;

    @Autowired
    private AppBundleStore store;

    private AppBundle hello() {
        return store.all().stream().filter(b -> "hello".equals(b.manifest().id())).findFirst().orElseThrow();
    }

    private String url(String hash, String file) {
        return "/apps-run/" + hash + "/" + file;
    }

    @Test
    void everyFontFileTheSharedStylesheetNamesIsServedToAnApp_withTheAppsHeadersAndTheLicenseBesideIt() {
        String css = new String(hello().files().get("_kit/report-fonts.css"), StandardCharsets.UTF_8);
        List<String> files = new ArrayList<>();
        Matcher named = Pattern.compile("url\\('\\.\\./(_fonts/[^']+)'\\)").matcher(css);
        while (named.find()) {
            files.add(named.group(1));
        }
        assertThat(files).as("the stylesheet names font files").hasSizeGreaterThanOrEqualTo(3);

        for (String file : files) {
            ResponseEntity<byte[]> res = http.getForEntity(url(hello().hash(), file), byte[].class);
            assertThat(res.getStatusCode().value()).as(file).isEqualTo(200);
            assertThat(res.getBody()).as(file).hasSizeGreaterThan(10_000);
            assertThat(res.getHeaders().getContentType().toString()).as(file).isEqualTo("font/woff2");
            assertThat(res.getHeaders().getFirst("Access-Control-Allow-Origin")).as(file).isEqualTo("*");
            assertThat(res.getHeaders().getFirst("Content-Security-Policy")).as(file).startsWith("sandbox allow-scripts;");
            assertThat(res.getHeaders().getFirst("Cache-Control")).as("a font changes with the product").isEqualTo("public, max-age=86400");
        }
        for (String license : List.of("_fonts/pretendard/OFL.txt", "_fonts/jetbrains-mono/OFL.txt")) {
            ResponseEntity<String> res = http.getForEntity(url(hello().hash(), license), String.class);
            assertThat(res.getStatusCode().value()).as(license).isEqualTo(200);
            assertThat(res.getBody()).as(license).contains("SIL OPEN FONT LICENSE");
        }
    }

    @Test
    void onlyTheShippedFilesAreServed_andOnlyToAnAppThatExists() {
        for (String file : List.of("_fonts/pretendard/missing.woff2", "_fonts/other/Face.woff2", "_fonts/", "_fonts",
                "_fonts/pretendard/PretendardVariable.woff2.map")) {
            ResponseEntity<String> res = http.getForEntity(url(hello().hash(), file), String.class);
            assertThat(res.getStatusCode().value()).as(file).isEqualTo(404);
        }
        ResponseEntity<String> unknown = http.getForEntity(
                url("0".repeat(64), "_fonts/pretendard/PretendardVariable.woff2"), String.class);
        assertThat(unknown.getStatusCode().value()).isEqualTo(404);
        assertThat(http.getForEntity("/apps-run/_fonts/pretendard/PretendardVariable.woff2", String.class)
                .getStatusCode().value()).isEqualTo(404);
    }
}
