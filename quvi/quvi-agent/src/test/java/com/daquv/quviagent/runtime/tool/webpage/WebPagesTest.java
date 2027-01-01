package com.daquv.quviagent.runtime.tool.webpage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * invariant — the server opens no connection to an address that is not on the public web: not when the address says so, not when a
 * name resolves to one (even beside a public one), and not when a public page redirects there. It connects to the very address it
 * checked, and carries nothing of the person or of an earlier hop.
 *
 * Rule: WS-I9
 */
class WebPagesTest {

    private LocalWeb web;

    @BeforeEach
    void open() throws Exception {
        web = new LocalWeb();
    }

    @AfterEach
    void close() {
        web.close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1", "127.8.8.8", "[::1]", "0.0.0.0", "10.1.2.3", "172.16.0.1", "192.168.0.10", "100.64.0.1",
            "169.254.169.254", "[fd00:ec2::254]", "[fe80::1]", "[::ffff:127.0.0.1]", "[64:ff9b::a9fe:a9fe]"})
    void anInternalAddressIsNeverConnectedTo(String host) {
        assertThatThrownBy(() -> web.pages(1000).get("http://" + host + "/latest/meta-data"))
                .isInstanceOf(WebPages.NotPublicException.class);
        assertThat(web.connected).isEmpty();
    }

    @Test
    void aNameIsRefusedWhenAnyAddressItResolvesToIsInternal() {
        web.name("intranet.example", "10.0.0.5").name("mixed.example", LocalWeb.PUBLIC, "127.0.0.1");

        for (String host : new String[]{"intranet.example", "mixed.example"}) {
            assertThatThrownBy(() -> web.pages(1000).get("http://" + host + "/"))
                    .isInstanceOf(WebPages.NotPublicException.class);
        }
        assertThat(web.connected).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://127.0.0.1/admin", "http://169.254.169.254/latest", "//10.0.0.1/", "http://intranet.example/"})
    void aRedirectToAnInternalAddressIsRefusedAfterTheFirstHop(String target) {
        web.name("intranet.example", "192.168.1.1").redirect("/go", target);

        assertThatThrownBy(() -> web.pages(1000).get("http://site.example/go"))
                .isInstanceOf(WebPages.NotPublicException.class);
        assertThat(web.connected).containsExactly(LocalWeb.PUBLIC);
    }

    @Test
    void aRedirectOutOfHttpIsRefusedAndALoopOfThemEnds() {
        web.redirect("/file", "file:///etc/passwd").redirect("/loop", "/loop");

        assertThatThrownBy(() -> web.pages(1000).get("http://site.example/file"))
                .isInstanceOf(WebPages.BadAddressException.class);
        assertThatThrownBy(() -> web.pages(1000).get("http://site.example/loop")).hasMessageContaining("redirects");
    }

    @Test
    void eachHopIsResolvedOnceConnectedToAtTheCheckedAddressAndCarriesNoCookie() throws Exception {
        web.name("other.example", "1.1.1.1").redirect("/go", "http://other.example/page").html("/page", "<p>hi</p>");

        WebPages.Response page = web.pages(1000).get("http://site.example/go");

        assertThat(page.url()).isEqualTo("http://other.example/page");
        assertThat(web.resolved).containsExactly("site.example", "other.example");
        assertThat(web.connected).containsExactly(LocalWeb.PUBLIC, "1.1.1.1");
        assertThat(web.requests).allSatisfy(h -> assertThat(h).doesNotContainKeys("Cookie", "Authorization", "Referer"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ftp://site.example/", "file:///etc/passwd", "jar:http://site.example/a!/b", "site.example",
            "http://", "http://user:pw@site.example/", "http://a b/", "http://site.example\\@127.0.0.1/"})
    void whatIsNotAPlainWebAddressIsNotOpened(String address) {
        assertThatThrownBy(() -> web.pages(1000).get(address)).isInstanceOf(WebPages.FetchException.class);
        assertThat(web.connected).isEmpty();
    }

    @Test
    void anAddressAsAPersonPastesItIsEncoded() throws Exception {
        assertThat(WebPages.parse(" https://한글.kr/위키/a b?q=값&x=%20#top ").toString())
                .isEqualTo("https://xn--bj0bj06e.kr/%EC%9C%84%ED%82%A4/a%20b?q=%EA%B0%92&x=%20");
    }

    @Test
    void theAnswerIsCutAtTheLimitCompressedOrNot() throws Exception {
        byte[] text = "a".repeat(5000).getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream zipped = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(zipped)) {
            gzip.write(text);
        }
        web.page("/plain", 200, Map.of("Content-Type", "text/plain"), text)
                .page("/gzip", 200, Map.of("Content-Type", "text/plain", "Content-Encoding", "gzip"), zipped.toByteArray());

        for (String path : new String[]{"/plain", "/gzip"}) {
            WebPages.Response small = web.pages(1000).get("http://site.example" + path);
            assertThat(small.cut()).isTrue();
            assertThat(small.body()).hasSize(1000);
            WebPages.Response whole = web.pages(5000).get("http://site.example" + path);
            assertThat(whole.cut()).isFalse();
            assertThat(whole.body()).hasSize(5000);
        }
    }

    @Test
    void koreanPagesReadInTheCharsetTheyDeclare() throws Exception {
        byte[] body = "<html><head><meta charset=\"euc-kr\"><title>공지</title></head><body><p>안녕하세요</p></body></html>"
                .getBytes(Charset.forName("EUC-KR"));
        web.page("/meta", 200, Map.of("Content-Type", "text/html"), body)
                .page("/header", 200, Map.of("Content-Type", "text/html; charset=EUC-KR"), body);

        for (String path : new String[]{"/meta", "/header"}) {
            PageText page = PageText.of(web.pages(10_000).get("http://site.example" + path));
            assertThat(page.title()).isEqualTo("공지");
            assertThat(page.text()).isEqualTo("안녕하세요");
        }
    }
}
