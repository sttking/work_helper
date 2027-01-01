package com.daquv.quvi.service.canvas;

/**
 * VFS path → 빌드 시 wrap 될 inline element 변환.
 *
 * <p>매핑:
 * <ul>
 *   <li>{@code styles.css} → {@code <style data-rid="styles.css">...</style>}</li>
 *   <li>{@code data/*.js}, {@code ui/*.js}, 기타 {@code *.js} → {@code <script data-rid="<path>">...</script>}</li>
 *   <li>{@code index.html} → wrap 없음 (베이스 골격). 반환값 null.</li>
 *   <li>그 외 → wrap 없음. null.</li>
 * </ul>
 */
public final class WrapperBuilder {

    private WrapperBuilder() {}

    public static String wrapAsRidElement(String path, String content) {
        if (path == null || content == null) return null;
        if ("index.html".equals(path)) return null;
        if (path.endsWith(".css")) {
            return "<style data-rid=\"" + escapeAttr(path) + "\">"
                    + content
                    + "</style>";
        }
        if (path.endsWith(".js")) {
            return "<script data-rid=\"" + escapeAttr(path) + "\">"
                    + content
                    + "</script>";
        }
        return null;
    }

    private static String escapeAttr(String s) {
        return s.replace("\"", "&quot;");
    }
}
