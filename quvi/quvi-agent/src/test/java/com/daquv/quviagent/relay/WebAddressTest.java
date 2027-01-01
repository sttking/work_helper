package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * boundary — which address a text is taken to hold: the one written, with Korean particles or punctuation behind it and with or
 * without its scheme, and never one that carries more than was written.
 *
 * Rule: PCF-I14
 */
class WebAddressTest {

    private static boolean holds(String text, String url) {
        return WebAddress.writtenIn(text).contains(WebAddress.key(url));
    }

    @Test
    void anAddressIsFoundAsPeopleWriteIt() {
        assertThat(holds("https://a.example/x?y=1을 봐줘", "https://a.example/x?y=1")).isTrue();
        assertThat(holds("(http://A.example/x).", "https://a.example/x#part")).isTrue();
        assertThat(holds("www.a.example 열어줘", "https://www.a.example/")).isTrue();
        assertThat(holds("[글](https://a.example/x)", "https://a.example/x")).isTrue();
        assertThat(holds("https://a.example/문서", "https://a.example/문서")).isTrue();
        assertThat(holds("{\"url\":\"https://a.example/x\",\"title\":\"t\"}", "https://a.example/x")).isTrue();
    }

    @Test
    void anAddressThatCarriesMoreThanWasWrittenIsAnother() {
        assertThat(holds("https://a.example/x", "https://a.example/x?d=secret")).isFalse();
        assertThat(holds("https://a.example/x", "https://a.example/x/secret")).isFalse();
        assertThat(holds("https://a.example/x", "https://secret.a.example/x")).isFalse();
        assertThat(holds("someone@a.example", "https://a.example")).isFalse();
        assertThat(holds(null, "https://a.example")).isFalse();
    }

    @Test
    void theSiteIsTheHostTheAddressReallyOpens() {
        assertThat(WebAddress.site("https://Known.example@made.example/x")).isEqualTo("made.example");
        assertThat(WebAddress.site("https://a.example/a b")).isNull();
    }

    @Test
    void theCardShowsALongAddressWhole() {
        String url = "https://a.example/" + "x".repeat(2_000) + "?d=the-end";
        assertThat(WebAddress.asked(url).arguments()).containsExactly("url: " + url);
    }
}
