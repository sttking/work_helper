package com.daquv.quviagent.workspace;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.daquv.quviagent.workspace.shell.CsvText;

/**
 * 페이지 하나가 부르는 곁의 파일들 — 불린 것만 읽는다. 다 실으면 frame 이 받는 크기를 넘는 페이지는 그림을 줄여 싣고, 그래도 넘치는 것은
 * 뺀 뒤 {@link #leftOut} 으로 센다.
 */
final class PageFolder implements WorkspaceHtmlInline.Folder {

    /** 합친 문서의 상한 — frame 에 맡기는 문서의 상한(12MB)보다 조금 작다. 화면이 문서 앞에 제 것을 보탠다. */
    static final long MAX_BYTES = 11L * 1024 * 1024;
    private static final long MAX_ONE_FILE = 64L * 1024 * 1024;
    // 그림 하나가 줄지 않고 실리는 크기.
    private static final long AS_IS_BYTES = 300 * 1024;
    private static final int[][] SIZES = {{2000, 1_500_000}, {1400, 300_000}, {700, 80_000}};
    private static final Map<String, String> FONTS = Map.of("woff2", "font/woff2", "woff", "font/woff", "ttf", "font/ttf", "otf", "font/otf");
    private static final Map<String, String> DRAWN = Map.of("svg", "image/svg+xml", "bmp", "image/bmp", "ico", "image/x-icon", "avif", "image/avif");

    private final Function<String, Path> find;
    private final int squeeze;
    private final Set<String> leftOut = new LinkedHashSet<>();
    // 실린 그림만 든다 — 그래서 합쳐도 MAX_BYTES 를 넘지 않는다.
    private final Map<String, String> placed = new HashMap<>();
    private long left;

    private PageFolder(Function<String, Path> find, int squeeze, long left) {
        this.find = find;
        this.squeeze = squeeze;
        this.left = left;
    }

    /** @param leftOut 폴더에 있으나 너무 커서 싣지 못한 파일의 수 */
    record Merged(String html, int leftOut) {
    }

    /**
     * @param at   페이지가 선 폴더 — 파일들의 뿌리에서 본 경로, 뿌리면 빈 문자열
     * @param find 뿌리에서 본 경로 → 파일. 없으면 null
     */
    static Merged merge(String html, String at, Function<String, Path> find) {
        for (int squeeze = 0; ; squeeze++) {
            PageFolder folder = new PageFolder(find, squeeze, MAX_BYTES - utf8Bytes(html));
            String merged = WorkspaceHtmlInline.inline(html, at, folder);
            if (folder.leftOut.isEmpty() || squeeze == SIZES.length) {
                return new Merged(merged, folder.leftOut.size());
            }
        }
    }

    /** 이름으로 찾는 표 — 맥이 만든 zip 의 이름은 자모가 풀려 있다. */
    static Function<String, Path> among(List<Workspace.Entry> files, String prefix, Function<String, Path> resolve) {
        Map<String, String> names = files.stream().filter(e -> e.name().startsWith(prefix)).collect(Collectors.toMap(
                e -> nfc(e.name().substring(prefix.length())), Workspace.Entry::name, (a, b) -> a));
        return path -> {
            String name = names.get(nfc(path));
            return name == null ? null : resolve.apply(name);
        };
    }

    // frame 은 UTF-8 바이트로 잰다 — 한글은 한 글자가 3바이트다.
    private static long utf8Bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }

    private static String nfc(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFC);
    }

    @Override
    public String text(String path) {
        Path file = WorkspaceFileKinds.isTextByName(path) ? find.apply(path) : null;
        if (file == null) {
            return null;
        }
        try {
            if (Files.size(file) > left) {
                leftOut.add(path);
                return null;
            }
            String text = CsvText.decodeOrUtf8(Files.readAllBytes(file));
            long bytes = utf8Bytes(text);
            // EUC-KR 의 글은 UTF-8 로 커진다.
            if (bytes > left) {
                leftOut.add(path);
                return null;
            }
            left -= bytes;
            return text;
        } catch (IOException e) {
            leftOut.add(path);
            return null;
        }
    }

    @Override
    public String data(String path) {
        // 남은 자리는 줄기만 하므로 한 번 못 실은 것은 다시 읽지 않는다.
        if (leftOut.contains(path)) {
            return null;
        }
        String again = placed.get(path);
        if (again != null) {
            if (again.length() > left) {
                leftOut.add(path);
                return null;
            }
            left -= again.length();
            return again;
        }
        String ext = WorkspaceFileKinds.extensionOf(path);
        String picture = WorkspaceImages.mediaType(path);
        String type = picture != null ? picture : FONTS.getOrDefault(ext, DRAWN.get(ext));
        Path file = type == null ? null : find.apply(path);
        if (file == null) {
            return null;
        }
        try {
            byte[] bytes = Files.size(file) > MAX_ONE_FILE ? null : Files.readAllBytes(file);
            // 움직이는 그림은 줄이면 멈춘다.
            if (bytes != null && squeeze > 0 && bytes.length > AS_IS_BYTES && picture != null && !"image/gif".equals(type)) {
                int[] size = SIZES[squeeze - 1];
                ReducedImage reduced = ReducedImage.within(bytes, type, size[1], size[0]);
                if (reduced.data().length < bytes.length) {
                    bytes = reduced.data();
                    type = reduced.mediaType();
                }
            }
            if (bytes == null || bytes.length * 4L / 3 > left) {
                leftOut.add(path);
                return null;
            }
            String data = "data:" + type + ";base64," + Base64.getEncoder().encodeToString(bytes);
            left -= data.length();
            placed.put(path, data);
            return data;
        } catch (IOException e) {
            leftOut.add(path);
            return null;
        }
    }
}
