package com.daquv.quviagent.apps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** invariant — 번들은 글 파일만 받고, 같은 내용은 어디서 읽어도 같은 해시이며, 글은 조각으로 쪼개도 그대로 돌아온다. */
class BundleTest {

    private static final AppLimits LIMITS = new AppLimits(1024, 4096, 10);

    private static Map<String, byte[]> files(String... pathAndContent) {
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("manifest.json", "{\"id\":\"a\",\"name\":\"A\"}".getBytes(StandardCharsets.UTF_8));
        for (int i = 0; i < pathAndContent.length; i += 2) {
            files.put(pathAndContent[i], pathAndContent[i + 1].getBytes(StandardCharsets.UTF_8));
        }
        return files;
    }

    @Test
    void theHashIsIndependentOfReadOrderAndMatchesTheRuleWrittenInTheContract() {
        Map<String, byte[]> a = files("index.html", "<p>한글</p>", "_kit/tokens.css", "");
        Map<String, byte[]> b = new LinkedHashMap<>();
        b.put("_kit/tokens.css", new byte[0]);
        b.put("index.html", "<p>한글</p>".getBytes(StandardCharsets.UTF_8));
        b.put("manifest.json", a.get("manifest.json"));

        assertThat(Bundle.hashOf(a)).isEqualTo(Bundle.hashOf(b));
        // 같은 규칙을 계약 스키마의 글만 보고 따로 구현한(파이썬 hashlib) 값이다.
        assertThat(Bundle.hashOf(a)).isEqualTo("3f68a19d99bd1496217ac39fd4d9a3dc1cf2ab45d6a4e3a9ef5718dfe2ee9ca4");
    }

    @Test
    void aNewContentIsANewHash() {
        assertThat(Bundle.hashOf(files("index.html", "a"))).isNotEqualTo(Bundle.hashOf(files("index.html", "b")));
        assertThat(Bundle.hashOf(files("index.html", "a")))
                .isNotEqualTo(Bundle.hashOf(files("index.htm", "la")));
    }

    @Test
    void binaryContentIsRefusedWhetherItIsNotUtf8OrHasNul() {
        Map<String, byte[]> png = files();
        png.put("logo.png", new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
        assertThatThrownBy(() -> Bundle.of(png, LIMITS)).isInstanceOf(AppRejectedException.class)
                .hasMessageContaining("logo.png").hasMessageContaining("binary");

        Map<String, byte[]> nul = files();
        nul.put("data.bin", new byte[] {'a', 0, 'b'});
        assertThatThrownBy(() -> Bundle.of(nul, LIMITS)).isInstanceOf(AppRejectedException.class)
                .hasMessageContaining("data.bin");
    }

    @Test
    void textWithAMultibyteCharacterRoundTripsToTheSameHash() {
        Bundle bundle = Bundle.of(files("index.html", "<p>가나다 😀</p>"), LIMITS);

        assertThat(Bundle.hashOfText(bundle.files())).isEqualTo(bundle.hash());
    }

    @Test
    void pathsMustBePlainRelativePaths() {
        for (String bad : new String[] {"../x.js", "a/../x.js", "/abs.js", "a//b.js", "a b.js", ".", "a/./b.js", "",
                "x".repeat(256)}) {
            Map<String, byte[]> files = files();
            files.put(bad, new byte[] {'x'});
            assertThatThrownBy(() -> Bundle.of(files, LIMITS)).as(bad).isInstanceOf(AppRejectedException.class);
        }
        assertThat(Bundle.of(files("a/b-c_d.min.js", "x", "_kit/t.css", "y"), LIMITS).files()).hasSize(3);
    }

    @Test
    void sizesAndCountsAreBounded() {
        assertThatThrownBy(() -> Bundle.of(files("big.js", "x".repeat(1025)), LIMITS))
                .isInstanceOf(AppRejectedException.class).hasMessageContaining("big.js");
        assertThatThrownBy(() -> Bundle.of(files("a.js", "x".repeat(1000), "b.js", "x".repeat(1000),
                "c.js", "x".repeat(1000), "d.js", "x".repeat(1000), "e.js", "x".repeat(100)), LIMITS))
                .isInstanceOf(AppRejectedException.class).hasMessageContaining("together");
        assertThatThrownBy(() -> Bundle.of(files("1", "x", "2", "x", "3", "x", "4", "x", "5", "x", "6", "x", "7", "x", "8", "x", "9", "x", "10", "x"), LIMITS))
                .isInstanceOf(AppRejectedException.class).hasMessageContaining("files");
        Map<String, byte[]> noManifest = files();
        noManifest.remove("manifest.json");
        assertThatThrownBy(() -> Bundle.of(noManifest, LIMITS)).isInstanceOf(AppRejectedException.class);
    }

    @Test
    void textThatUtf8CannotWriteIsRefused() {
        assertThatThrownBy(() -> Bundle.encodeText("a.txt", "bad \uD800 surrogate"))
                .isInstanceOf(AppRejectedException.class);
    }
}
