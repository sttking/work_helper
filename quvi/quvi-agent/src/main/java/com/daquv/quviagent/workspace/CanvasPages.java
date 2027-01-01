package com.daquv.quviagent.workspace;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.daquv.quviagent.workspace.shell.CsvText;

/**
 * Canvas 가 한 덩어리로 다루는 작업 공간의 페이지 — 진입 파일이 든 폴더와 그 아래 전부이고, 폴더가 없는 최상위 파일은 그 파일
 * 하나다. 옆 폴더({@code dash/v1/} 옆의 {@code dash/v2/})는 들지 않는다. OpenInCanvas 가 센 파일과 화면이 받는 문서가 같은
 * 길을 지난다.
 */
public final class CanvasPages {

    // 앱으로 저장할 때만 잰다 — 여는 것은 불린 파일만 싣고 큰 그림을 줄이므로 폴더의 크기를 묻지 않는다.
    static final int MAX_FILES = 40;
    static final long MAX_TOTAL_BYTES = 8L * 1024 * 1024;

    /**
     * @param fileCount 폴더의 글 파일 수 — 진입 파일과 곁 파일을 합쳐서다
     * @param leftOut   너무 커서 싣지 못한 곁 파일의 수
     */
    public record Page(String html, int fileCount, int leftOut) {
    }

    private CanvasPages() {
    }

    public static boolean isPage(String name) {
        String ext = WorkspaceFileKinds.extensionOf(name);
        return "html".equals(ext) || "htm".equals(ext);
    }

    /**
     * 진입 파일의 {@code outputs/} 기준 경로. {@code .html}·{@code .htm} 이 아니면 던진다.
     *
     * @throws IllegalArgumentException 모델·화면에 그대로 보일 사유
     */
    public static String entryOf(String name) {
        String entry = SessionWorkspaceService.outputPath(name);
        if (!isPage(entry)) {
            throw new IllegalArgumentException("Only an .html file opens in the Canvas.");
        }
        return entry;
    }

    /**
     * @param entry {@link #entryOf} 를 지난 경로
     * @return 이름은 {@code outputs/...} 꼴, 진입 파일이 맨 앞. 진입 파일이 없으면 빈 목록
     */
    public static List<Workspace.Entry> files(Workspace workspace, String userId, String sessionId, String entry)
            throws IOException {
        String entryName = Workspace.OUTPUT_DIR + "/" + entry;
        String folder = folderOf(entry);
        List<Workspace.Entry> all = workspace.list(userId, sessionId);
        if (all.stream().noneMatch(e -> e.name().equals(entryName))) {
            return List.of();
        }
        // 앞 판은 혼자 열린다 — 곁의 것은 다른 파일의 앞 판이다.
        List<Workspace.Entry> picked = folder.isEmpty() || Workspace.isEarlierVersion(entryName)
                ? all.stream().filter(e -> e.name().equals(entryName)).toList()
                : all.stream().filter(e -> e.name().startsWith(Workspace.OUTPUT_DIR + "/" + folder)
                        && !Workspace.isEarlierVersion(e.name())).toList();
        return picked.stream()
                .sorted((a, b) -> Boolean.compare(b.name().equals(entryName), a.name().equals(entryName)))
                .toList();
    }

    /**
     * 진입 파일에 같은 폴더의 stylesheet·script·그림을 합친 문서. 진입 파일이 없으면 empty.
     *
     * @throws IllegalArgumentException 이름이 .html 이 아니다
     */
    public static Optional<Page> merged(Workspace workspace, String userId, String sessionId, String name)
            throws IOException {
        String entry = entryOf(name);
        String entryName = Workspace.OUTPUT_DIR + "/" + entry;
        Path file = workspace.resolve(userId, sessionId, entryName).orElse(null);
        if (file == null) {
            return Optional.empty();
        }
        String folder = Workspace.OUTPUT_DIR + "/" + folderOf(entry);
        // 앞 판은 혼자 열린다 — 곁의 것은 다른 파일의 앞 판이다.
        List<Workspace.Entry> beside = folderOf(entry).isEmpty() || Workspace.isEarlierVersion(entryName) ? List.of()
                : workspace.list(userId, sessionId).stream()
                        .filter(e -> e.name().startsWith(folder) && !Workspace.isEarlierVersion(e.name())).toList();
        // LoadFromCanvas 가 소스에 붙이는 것과 같은 표식 — 화면이 이 번호(qid)로 요소를 가리키면 모델이 소스에서 같은 자리를 찾는다.
        PageFolder.Merged made = PageFolder.merge(CanvasElementIds.stamp(Files.readString(file, StandardCharsets.UTF_8)), "",
                PageFolder.among(beside, folder, n -> workspace.resolve(userId, sessionId, n).orElse(null)));
        int texts = (int) beside.stream().filter(e -> WorkspaceFileKinds.isTextByName(e.name())).count();
        return Optional.of(new Page(made.html(), Math.max(1, texts), made.leftOut()));
    }

    // doctype 은 문서의 맨 앞에 남아야 페이지가 쓴 대로 그려진다. 화면의 injectAtDocumentStart 와 같은 자리다.
    private static final Pattern LEADING_DOCTYPE = Pattern.compile("\\A\\s*<!doctype\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern DECLARED_SHADOW = Pattern.compile("shadowrootmode", Pattern.CASE_INSENSITIVE);

    /** 페이지가 쓴 어떤 것보다 먼저 {@code head} 가 서게 한다. 파서가 만드는 shadow root 는 head 의 가드가 못 보므로 두지 않는다. */
    public static String withHead(String page, String head) {
        if (head.isEmpty()) {
            return page;
        }
        String plain = DECLARED_SHADOW.matcher(page).replaceAll("data-shadowrootmode");
        Matcher doctype = LEADING_DOCTYPE.matcher(plain);
        int at = doctype.find() ? doctype.end() : 0;
        return plain.substring(0, at) + head + plain.substring(at);
    }

    /**
     * 글로만 된 묶음(저장한 앱)의 페이지를 한 장으로 — 곁의 script·stylesheet·SVG 가 문서 안에 든다.
     *
     * @param files 페이지에서 본 경로 → 글
     */
    public static String single(String html, Map<String, String> files) {
        return WorkspaceHtmlInline.inline(html, "", new WorkspaceHtmlInline.Folder() {
            @Override
            public String text(String path) {
                return files.get(path);
            }

            @Override
            public String data(String path) {
                String svg = path.toLowerCase(Locale.ROOT).endsWith(".svg") ? files.get(path) : null;
                return svg == null ? null : "data:image/svg+xml;base64,"
                        + Base64.getEncoder().encodeToString(svg.getBytes(StandardCharsets.UTF_8));
            }
        });
    }

    /** 갇힌 frame 에 그릴 수 있는 파일인가 — 페이지이거나, 페이지로 만들어 보이는 메일. */
    public static boolean framed(String name) {
        return isPage(name) || MailFile.isMail(name);
    }

    /** 저장한 메일을 한 장으로. @throws PreviewException 메일로 읽히지 않는다 */
    public static String mail(Path file, String language) throws IOException {
        if (Files.size(file) > MailFile.MAX_BYTES) {
            throw new PreviewException(PreviewException.Reason.TOO_HEAVY, "the mail is too large to draw");
        }
        try {
            return MailFile.read(file).page(language);
        } catch (IOException e) {
            throw new PreviewException(PreviewException.Reason.BROKEN, "the mail could not be read", e);
        }
    }

    /**
     * 첨부한 페이지 — 풀린 zip 의 것이면 그 zip 의 폴더 전체에서 곁의 파일을 찾는다. 없으면 empty.
     *
     * @param language 메일의 머리를 적는 언어. 모르면 null
     * @throws PreviewException 글이 아니다
     */
    public static Optional<Page> attached(Workspace workspace, String userId, String sessionId, String name, String language)
            throws IOException {
        Path file = workspace.resolve(userId, sessionId, name).orElse(null);
        if (file == null || !framed(name)) {
            return Optional.empty();
        }
        if (!isPage(name)) {
            return Optional.of(new Page(mail(file, language), 1, 0));
        }
        if (Files.size(file) > PageFolder.MAX_BYTES) {
            throw new PreviewException(PreviewException.Reason.TOO_HEAVY, "the page is too large to draw");
        }
        // 저장된 웹 페이지는 EUC-KR 이 흔하다.
        String html = CsvText.decodeOrUtf8(Files.readAllBytes(file));
        if (html.indexOf('\0') >= 0) {
            throw new PreviewException(PreviewException.Reason.BROKEN, "the file is not a page");
        }
        String root = name.substring(0, name.indexOf('/') + 1);
        List<Workspace.Entry> beside = root.isEmpty() ? List.of() : workspace.list(userId, sessionId);
        PageFolder.Merged made = PageFolder.merge(html, name.substring(root.length(), Math.max(root.length(), name.lastIndexOf('/') + 1)),
                PageFolder.among(beside, root, n -> workspace.resolve(userId, sessionId, n).orElse(null)));
        return Optional.of(new Page(made.html(), 1, made.leftOut()));
    }

    /**
     * 앱으로 저장할 초안 — 진입 파일이 든 폴더의 파일 모두, 폴더 기준 경로 → 바이트. 글인지는 보지 않는다(저장하는 쪽이 한다).
     *
     * @param entry {@link #entryOf} 를 지난 경로
     * @return 진입 파일이 없으면 빈 것
     * @throws IllegalArgumentException 파일이 너무 많거나 크다
     */
    public static Map<String, byte[]> draftFiles(Workspace workspace, String userId, String sessionId, String entry)
            throws IOException {
        List<Workspace.Entry> picked = files(workspace, userId, sessionId, entry);
        if (picked.size() > MAX_FILES) {
            throw new IllegalArgumentException("The folder has " + picked.size() + " files — at most " + MAX_FILES
                    + " can be saved as an app.");
        }
        if (picked.stream().mapToLong(Workspace.Entry::sizeBytes).sum() > MAX_TOTAL_BYTES) {
            throw new IllegalArgumentException("The folder is larger than " + MAX_TOTAL_BYTES + " bytes in total.");
        }
        Map<String, byte[]> out = new LinkedHashMap<>();
        for (Workspace.Entry e : picked) {
            Path file = workspace.resolve(userId, sessionId, e.name()).orElse(null);
            if (file != null) {
                out.put(relative(entry, e), Files.readAllBytes(file));
            }
        }
        return out;
    }

    /** @return 진입 파일이 든 폴더({@code outputs/} 기준, {@code /} 로 끝남). 최상위 파일이면 빈 문자열 */
    static String folderOf(String entry) {
        return entry.substring(0, entry.lastIndexOf('/') + 1);
    }

    private static String relative(String entry, Workspace.Entry file) {
        return file.name().substring((Workspace.OUTPUT_DIR + "/" + folderOf(entry)).length());
    }
}
