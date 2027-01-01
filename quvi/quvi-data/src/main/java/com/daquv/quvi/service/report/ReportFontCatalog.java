package com.daquv.quvi.service.report;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 배포가 자산 폴더({@code DOMAIN_ASSETS_DIR/fonts/} — 로고와 같은 폴더)에 넣어 둔 보고서 글꼴. 두 모양을 받는다.
 * <ul>
 *   <li>낱 파일 — {@code fonts/} 바로 아래. 글꼴 이름·굵기는 파일 이름에서 읽는다({@code KRA-Bold.woff2} → {@code KRA}, 700).</li>
 *   <li>묶음 — 웹용 배포본의 {@code .css} 와 그것이 가리키는 조각 파일들. {@code fonts/} 에 평면으로 넣어도, 아래 폴더 하나에
 *       넣어도 된다. 그 CSS 의 {@code @font-face} 가 정본이라 이름·굵기 범위·{@code unicode-range} 를 그대로 쓰고, 파일 경로만
 *       data URL 로 바꾼다. 조각은 CSS 가 적은 경로에 없으면 같은 폴더에서 파일 이름으로 찾는다(평면으로 풀어 넣은 경우).
 *       CSS 가 가리키는 파일은 낱 파일로 세지 않는다.</li>
 * </ul>
 *
 * <p>보고서의 기본 글꼴이 되지 않는다 — 보고서가 {@code font-family} 로 이름을 부른 글꼴만 {@link #facesFor} 가 싣는다. 폴더가
 * 없거나 비면 아무 글꼴도 없고 지금과 같다.
 *
 * <p>함정: 파일을 DB 로 옮기지 말 것 — 제품은 바이너리를 영구히 두지 않는다. 글꼴은 배포의 자산이고 설치가 넣는다.
 */
@Slf4j
@Service
public class ReportFontCatalog {

    // 한글 글꼴 한 벌이 수 MB 다. 보고서 한 장이 이보다 많이 부르면 넘는 것은 싣지 않는다 — 화면은 기본 글꼴로 그린다.
    static final long MAX_FACE_BYTES = 30L * 1024 * 1024;

    private static final Map<String, String> FORMATS = Map.of(
            "woff2", "woff2", "woff", "woff", "ttf", "truetype", "otf", "opentype");
    private static final Map<String, String> MIME = Map.of(
            "woff2", "font/woff2", "woff", "font/woff", "ttf", "font/ttf", "otf", "font/otf");
    private static final Map<String, Integer> WEIGHTS = Map.ofEntries(
            Map.entry("thin", 100), Map.entry("hairline", 100),
            Map.entry("extralight", 200), Map.entry("ultralight", 200),
            Map.entry("light", 300),
            Map.entry("regular", 400), Map.entry("normal", 400), Map.entry("book", 400),
            Map.entry("medium", 500),
            Map.entry("semibold", 600), Map.entry("demibold", 600),
            Map.entry("bold", 700),
            Map.entry("extrabold", 800), Map.entry("ultrabold", 800), Map.entry("heavy", 800),
            Map.entry("black", 900));
    // CSS 문자열 안에 그대로 들어간다 — 따옴표·역슬래시·꺾쇠가 섞인 이름은 받지 않는다.
    private static final Pattern SAFE_FAMILY = Pattern.compile("[\\p{L}\\p{N} _.-]{1,64}");
    // 보고서 문서 어디의 선언이든(<style>·style 속성). 값은 따옴표 친 이름·맨 이름이 쉼표로 이어진 것이다 — 맨 이름은 따옴표에서
    // 끊어 style="font-family:KRA" 의 닫는 따옴표를 넘지 않고, 따옴표 친 이름은 그 안의 무엇이든 받는다.
    private static final String NAME = "(?:\"[^\"<>]*\"|'[^'<>]*'|[^;}{\"'<>,]+)";
    private static final Pattern FONT_FAMILY_DECL = Pattern.compile(
            "font-family\\s*:\\s*(" + NAME + "(?:\\s*,\\s*" + NAME + ")*)", Pattern.CASE_INSENSITIVE);
    private static final Pattern FAMILY_NAME = Pattern.compile("\"([^\"]*)\"|'([^']*)'|([^,\"']+)");
    // 묶음 CSS — 주석을 걷고 @font-face 블록만 쓴다. 그 밖의 규칙(@import 등)은 버린다.
    private static final Pattern CSS_COMMENT = Pattern.compile("/\\*.*?\\*/", Pattern.DOTALL);
    private static final Pattern FONT_FACE_BLOCK = Pattern.compile("@font-face\\s*\\{([^{}]*)}", Pattern.CASE_INSENSITIVE);
    private static final Pattern BLOCK_FAMILY = Pattern.compile("font-family\\s*:\\s*([\"']?)([^;\"'}]+)\\1",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CSS_URL = Pattern.compile("url\\(\\s*([\"']?)([^)\"']+)\\1\\s*\\)", Pattern.CASE_INSENSITIVE);

    public record Face(String family, int weight, boolean italic, String file, String format) {}

    /** 묶음의 {@code @font-face} 하나 — {@code body} 는 중괄호 안 선언 그대로, {@code base} 는 그 CSS 가 있는 폴더. */
    record BundleFace(String family, String body, Path base) {}

    private final Path dir;
    private final Map<Path, Cached> encoded = new ConcurrentHashMap<>();

    private record Cached(long modified, long size, String base64) {}

    public ReportFontCatalog(@Value("${app.report-fonts.dir:/app/domain-assets/fonts}") String dir) {
        this.dir = Path.of(dir);
    }

    /** 파일 이름 순. 폴더가 없으면 빈 목록. */
    public List<Face> faces() {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        Set<String> inBundles = referencedNames(bundleFacesIn(dir));
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(Files::isRegularFile)
                    .map(p -> p.getFileName().toString())
                    .filter(name -> !inBundles.contains(name))
                    .sorted()
                    .map(ReportFontCatalog::parse)
                    .filter(f -> f != null)
                    .toList();
        } catch (IOException e) {
            log.warn("보고서 글꼴 폴더를 읽지 못함 ({}): {}", dir, e.toString());
            return List.of();
        }
    }

    /** 묶음의 {@code @font-face} 들 — {@code fonts/} 바로 아래 CSS 먼저, 그다음 폴더 이름 순. 폴더가 없으면 빈 목록. */
    List<BundleFace> bundleFaces() {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        List<BundleFace> out = new ArrayList<>(bundleFacesIn(dir));
        try (Stream<Path> dirs = Files.list(dir)) {
            for (Path bundle : dirs.filter(Files::isDirectory).sorted().toList()) {
                out.addAll(bundleFacesIn(bundle));
            }
        } catch (IOException e) {
            log.warn("보고서 글꼴 묶음을 읽지 못함 ({}): {}", dir, e.toString());
        }
        return out;
    }

    private List<BundleFace> bundleFacesIn(Path folder) {
        List<BundleFace> out = new ArrayList<>();
        try (Stream<Path> files = Files.list(folder)) {
            for (Path css : files.filter(p -> Files.isRegularFile(p)
                            && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".css"))
                    .sorted().toList()) {
                out.addAll(parseBundle(Files.readString(css, StandardCharsets.UTF_8), folder));
            }
        } catch (IOException e) {
            log.warn("보고서 글꼴 묶음을 읽지 못함 ({}): {}", folder, e.toString());
        }
        return out;
    }

    private static Set<String> referencedNames(List<BundleFace> faces) {
        Set<String> names = new HashSet<>();
        for (BundleFace face : faces) {
            Matcher url = CSS_URL.matcher(face.body());
            while (url.find()) {
                String path = pathOf(url.group(2).strip());
                names.add(path.substring(path.lastIndexOf('/') + 1));
            }
        }
        return names;
    }

    private static String pathOf(String ref) {
        int q = ref.indexOf('?');
        int h = ref.indexOf('#');
        int cut = q < 0 ? h : h < 0 ? q : Math.min(q, h);
        return cut >= 0 ? ref.substring(0, cut) : ref;
    }

    static List<BundleFace> parseBundle(String css, Path base) {
        List<BundleFace> out = new ArrayList<>();
        Matcher block = FONT_FACE_BLOCK.matcher(CSS_COMMENT.matcher(css).replaceAll(""));
        while (block.find()) {
            String body = block.group(1);
            Matcher family = BLOCK_FAMILY.matcher(body);
            // 문서의 <style> 안에 그대로 들어간다 — 꺾쇠가 있으면 그 블록을 버린다.
            if (!family.find() || body.indexOf('<') >= 0 || body.indexOf('>') >= 0) {
                continue;
            }
            String name = family.group(2).strip();
            if (SAFE_FAMILY.matcher(name).matches()) {
                out.add(new BundleFace(name, body, base));
            }
        }
        return out;
    }

    /** 보고서가 {@code font-family} 로 부를 수 있는 이름 — 같은 이름의 굵기 여럿은 하나로. */
    public List<String> families() {
        Set<String> names = new LinkedHashSet<>();
        faces().forEach(f -> names.add(f.family()));
        bundleFaces().forEach(f -> names.add(f.family()));
        return List.copyOf(names);
    }

    /**
     * 이 문서가 {@code font-family} 로 부른 글꼴의 {@code @font-face} 들 — 파일이 data URL 로 들어간다(보고서 창은 밖을 못 읽는다).
     * 부른 글꼴이 없으면 빈 글.
     */
    public String facesFor(String html) {
        if (html == null || html.isBlank()) {
            return "";
        }
        return facesForFamilies(calledFamilies(html));
    }

    /** 이름으로 고른 글꼴의 {@code @font-face} 들 — 대소문자를 가리지 않는다. 같은 이름 집합이면 순서와 무관하게 같은 글이다. */
    public String facesForFamilies(Collection<String> names) {
        if (names == null || names.isEmpty()) {
            return "";
        }
        List<Face> all = faces();
        List<BundleFace> bundles = bundleFaces();
        if (all.isEmpty() && bundles.isEmpty()) {
            return "";
        }
        Set<String> called = new HashSet<>();
        names.forEach(n -> called.add(n.strip().toLowerCase(Locale.ROOT)));
        StringBuilder css = new StringBuilder();
        long total = 0;
        for (BundleFace face : bundles) {
            if (!called.contains(face.family().toLowerCase(Locale.ROOT))) {
                continue;
            }
            String inlined = inline(face);
            if (inlined == null) {
                continue;
            }
            total += inlined.length();
            if (total > MAX_FACE_BYTES) {
                log.warn("보고서 글꼴이 한 문서에 너무 많아 {} 묶음의 일부부터 싣지 않음", face.base().getFileName());
                return css.toString();
            }
            css.append("@font-face{").append(inlined).append("}\n");
        }
        for (Face face : all) {
            if (!called.contains(face.family().toLowerCase(Locale.ROOT))) {
                continue;
            }
            String base64 = base64Of(dir.resolve(face.file()));
            if (base64 == null) {
                continue;
            }
            total += base64.length();
            if (total > MAX_FACE_BYTES) {
                log.warn("보고서 글꼴이 한 문서에 너무 많아 {} 부터 싣지 않음", face.file());
                break;
            }
            css.append("@font-face{font-family:'").append(face.family()).append("';")
                    .append("src:url(data:").append(MIME.get(extensionOf(face.file()))).append(";base64,")
                    .append(base64).append(") format('").append(face.format()).append("');")
                    .append("font-weight:").append(face.weight()).append(';')
                    .append("font-style:").append(face.italic() ? "italic" : "normal").append(';')
                    .append("font-display:swap;}\n");
        }
        return css.toString();
    }

    static Set<String> calledFamilies(String html) {
        Set<String> names = new HashSet<>();
        Matcher m = FONT_FAMILY_DECL.matcher(html);
        while (m.find()) {
            Matcher n = FAMILY_NAME.matcher(m.group(1));
            while (n.find()) {
                String raw = n.group(1) != null ? n.group(1) : n.group(2) != null ? n.group(2) : n.group(3);
                String name = raw.replace("!important", "").strip();
                if (!name.isEmpty()) {
                    names.add(name.toLowerCase(Locale.ROOT));
                }
            }
        }
        return names;
    }

    /** 글꼴 파일이 아니거나 이름을 쓸 수 없으면 null. */
    static Face parse(String fileName) {
        String ext = extensionOf(fileName);
        String format = FORMATS.get(ext);
        if (format == null) {
            return null;
        }
        String stem = fileName.substring(0, fileName.length() - ext.length() - 1);
        String family = stem;
        int weight = 400;
        boolean italic = false;
        int dash = stem.lastIndexOf('-');
        if (dash > 0) {
            String suffix = stem.substring(dash + 1).toLowerCase(Locale.ROOT);
            boolean suffixItalic = suffix.endsWith("italic");
            String weightWord = suffixItalic ? suffix.substring(0, suffix.length() - "italic".length()) : suffix;
            Integer w = weightWord.isEmpty() ? Integer.valueOf(400) : WEIGHTS.get(weightWord);
            if (w != null) {
                family = stem.substring(0, dash);
                weight = w;
                italic = suffixItalic;
            }
        }
        family = family.strip();
        if (!SAFE_FAMILY.matcher(family).matches()) {
            log.warn("보고서 글꼴 파일 이름을 글꼴 이름으로 쓸 수 없어 건너뜀: {}", fileName);
            return null;
        }
        return new Face(family, weight, italic, fileName, format);
    }

    /**
     * 블록의 {@code url(...)} 을 data URL 로 바꾼 선언. 가리키는 파일이 묶음 폴더 밖이거나, 글꼴이 아니거나, 읽을 수 없으면 null —
     * 그 블록만 빠지고 나머지 범위는 실린다.
     */
    private String inline(BundleFace face) {
        Path root = face.base().toAbsolutePath().normalize();
        Matcher url = CSS_URL.matcher(face.body());
        StringBuilder out = new StringBuilder();
        while (url.find()) {
            String ref = url.group(2).strip();
            if (ref.regionMatches(true, 0, "data:", 0, 5)) {
                url.appendReplacement(out, Matcher.quoteReplacement(url.group()));
                continue;
            }
            String path = pathOf(ref);
            if (path.contains(":") || path.startsWith("/")) {
                return null;
            }
            Path file = root.resolve(path).normalize();
            if (!file.startsWith(root) || !Files.isRegularFile(file)) {
                // 평면으로 풀어 넣은 묶음 — CSS 는 하위 폴더를 적었지만 조각은 CSS 옆에 있다.
                file = root.resolve(file.getFileName().toString()).normalize();
            }
            String mime = MIME.get(extensionOf(file.getFileName().toString()));
            if (!file.startsWith(root) || mime == null || !Files.isRegularFile(file)) {
                return null;
            }
            String base64 = base64Of(file);
            if (base64 == null) {
                return null;
            }
            url.appendReplacement(out, Matcher.quoteReplacement("url(data:" + mime + ";base64," + base64 + ")"));
        }
        url.appendTail(out);
        return out.toString();
    }

    private static String extensionOf(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    // 파일이 바뀌면(시각·크기) 다시 읽는다 — 설치가 파일을 갈아 끼워도 재기동이 필요 없다.
    private String base64Of(Path file) {
        try {
            long modified = Files.getLastModifiedTime(file).toMillis();
            long size = Files.size(file);
            Cached hit = encoded.get(file);
            if (hit != null && hit.modified() == modified && hit.size() == size) {
                return hit.base64();
            }
            String base64 = Base64.getEncoder().encodeToString(Files.readAllBytes(file));
            encoded.put(file, new Cached(modified, size, base64));
            return base64;
        } catch (IOException e) {
            log.warn("보고서 글꼴 파일을 읽지 못함 ({}): {}", file, e.toString());
            return null;
        }
    }
}
