package com.daquv.quvi.service.canvas;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

/**
 * Purpose: invariant — `CanvasVirtualFs` (v3 path-based) 의 in-memory VFS contract — 보고서의 view spec 파일
 *          (index.html / data/*.js / ui/*.js)을 단일 VFS 에 누적·serialize 한다:
 *          (1) **write/read round-trip** + alphabetical snapshot ordering,
 *          (2) **serialize → fromSerialized round-trip** (DB 영속 후 복원),
 *          (3) **legacy v2 HTML 호환**: 단일 HTML body → `index.html` 로 wrap (운영 중 v2→v3
 *              migration 의 의도된 비대칭),
 *          (4) **fail-soft on parse**: invalid JSON / null / empty → 빈 VFS 또는 `index.html`
 *              wrap (NPE 아님).
 *
 * Rule: CR-I14
 */
public class CanvasVirtualFsTest {

    @Test
    public void emptyVfs_isEmpty() {
        CanvasVirtualFs vfs = CanvasVirtualFs.empty();
        assertThat(vfs.isEmpty()).isTrue();
        assertThat(vfs.snapshot()).isEmpty();
    }

    @Test
    public void writeAndRead_roundTrip() {
        CanvasVirtualFs vfs = CanvasVirtualFs.empty();
        vfs.write("ui/render.js", "console.log('x');");
        assertThat(vfs.read("ui/render.js")).isEqualTo("console.log('x');");
    }

    @Test
    public void snapshot_isAlphabeticallySorted() {
        CanvasVirtualFs vfs = CanvasVirtualFs.empty();
        vfs.write("ui/render.js", "u");
        vfs.write("data/engine.js", "d");
        vfs.write("index.html", "i");

        assertThat(vfs.snapshot().keySet())
                .containsExactly("data/engine.js", "index.html", "ui/render.js");
    }

    @Test
    public void serializeAndDeserialize_roundTrip() {
        CanvasVirtualFs original = CanvasVirtualFs.empty();
        original.write("index.html", "<html></html>");
        original.write("data/engine.js", "var x = 1;");

        String json = original.serialize();
        CanvasVirtualFs restored = CanvasVirtualFs.fromSerialized(json);

        assertThat(restored.read("index.html")).isEqualTo("<html></html>");
        assertThat(restored.read("data/engine.js")).isEqualTo("var x = 1;");
        assertThat(restored.snapshot()).hasSize(2);
    }

    @Test
    public void fromSerialized_legacyHtml_wrapsAsIndexHtml() {
        // legacy v2 단일 HTML 은 index.html 한 파일로 자동 wrap
        String legacy = "<html><body><h1>Old report</h1></body></html>";
        CanvasVirtualFs vfs = CanvasVirtualFs.fromSerialized(legacy);

        assertThat(vfs.read("index.html")).isEqualTo(legacy);
        assertThat(vfs.snapshot()).hasSize(1);
    }

    @Test
    public void fromSerialized_emptyOrNull_returnsEmpty() {
        assertThat(CanvasVirtualFs.fromSerialized(null).isEmpty()).isTrue();
        assertThat(CanvasVirtualFs.fromSerialized("").isEmpty()).isTrue();
        assertThat(CanvasVirtualFs.fromSerialized("   ").isEmpty()).isTrue();
    }

    @Test
    public void fromSerialized_scalarValues_readAsText_nullDropped() {
        // 소스 보기(source-view.js parseFiles)가 같은 표로 맞춘다 — 갈리면 적용한 소스가 다르게 읽힌다.
        CanvasVirtualFs vfs = CanvasVirtualFs.fromSerialized("{\"a.js\": 1, \"b.js\": true, \"c.js\": null}");
        assertThat(vfs.snapshot()).containsExactly(entry("a.js", "1"), entry("b.js", "true"));
    }

    @Test
    public void fromSerialized_nestedValue_fallsBackToIndexHtmlWrap() {
        String nested = "{\"index.html\": \"<p></p>\", \"data\": {\"a.js\": \"x\"}}";
        assertThat(CanvasVirtualFs.fromSerialized(nested).snapshot()).containsExactly(entry("index.html", nested));
    }

    @Test
    public void fromSerialized_invalidJson_fallsBackToIndexHtmlWrap() {
        String malformed = "{not valid json";
        CanvasVirtualFs vfs = CanvasVirtualFs.fromSerialized(malformed);
        // JSON 파싱 실패 → index.html 로 wrap (안전한 fallback)
        assertThat(vfs.read("index.html")).isEqualTo(malformed);
    }

}
