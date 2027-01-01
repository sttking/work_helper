package com.daquv.quviagent.workspace;

import java.util.Locale;
import java.util.Set;

/**
 * 작업 공간 파일의 종류 — 확장자로 결정적이다(LLM 분류 없음). 종류가 곧 여는 방법이다:
 * TABLE 은 시트·행으로, DOCUMENT 는 추출한 글로, TEXT 는 그대로, IMAGE 는 그림을 받는 모델에게만 그 turn 동안 보이고,
 * ARCHIVE 는 올릴 때 풀려 안의 파일이 목록에 선다.
 *
 * <p>wire 전송 형태도 여기서 가른다({@link #isTextByName}): 글 파일은 UTF-8 로, 나머지는 base64 로 — 글이
 * 아닌 것을 글로 보내면 바이트가 깨진다(xlsx 가 base64 덩어리로 LLM 에 들어가던 회귀의 반대편).
 */
public final class WorkspaceFileKinds {

    public enum Kind { TABLE, DOCUMENT, TEXT, IMAGE, ARCHIVE, OTHER }

    private static final Set<String> TABLE = Set.of("csv", "tsv", "xlsx", "xls");
    private static final Set<String> DOCUMENT = Set.of("pdf", "docx", "pptx", "hwpx", "hwp");
    private static final Set<String> TEXT = Set.of("txt", "md", "markdown", "json", "jsonl", "sql", "yaml", "yml",
            "xml", "html", "htm", "log", "csv", "tsv", "ini", "properties", "toml",
            "js", "mjs", "css");
    private static final Set<String> IMAGE = Set.of("png", "jpg", "jpeg", "gif", "webp", "bmp", "svg");
    private static final Set<String> ARCHIVE = Set.of("zip");
    private static final Set<String> MEDIA = Set.of("mp4", "m4v", "mov", "webm", "ogv", "mp3", "m4a", "wav", "ogg", "oga");

    private WorkspaceFileKinds() {}

    public static Kind kindOf(String name) {
        String ext = extensionOf(name);
        if (TABLE.contains(ext)) return Kind.TABLE;
        if (DOCUMENT.contains(ext)) return Kind.DOCUMENT;
        if (TEXT.contains(ext)) return Kind.TEXT;
        if (IMAGE.contains(ext)) return Kind.IMAGE;
        if (ARCHIVE.contains(ext)) return Kind.ARCHIVE;
        return Kind.OTHER;
    }

    /** 동영상·소리인가 — 글이나 표보다 훨씬 커서 크기 상한이 따로다. */
    public static boolean isMedia(String name) {
        return MEDIA.contains(extensionOf(name));
    }

    /** wire 로 UTF-8 글자 그대로 실어도 되는가. csv·tsv 는 표지만 글이다. */
    public static boolean isTextByName(String name) {
        return TEXT.contains(extensionOf(name));
    }

    public static String extensionOf(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) return "";
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
