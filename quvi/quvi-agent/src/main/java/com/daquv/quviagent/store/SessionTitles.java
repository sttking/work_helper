package com.daquv.quviagent.store;

import java.util.regex.Pattern;

import com.daquv.quviagent.support.PersonTags;

/** 대화 제목을 짓는 규칙 — 첫 말 앞부분으로 임시 제목을 채우고, 첫 턴이 끝나면 LLM 이 지은 짧은 제목으로 갈아 끼운다(사람이 바꾼 제목은 덮지 않음). */
public final class SessionTitles {

    public static final int TITLE_MAX = 60;
    public static final int GENERATED_MAX = 28;
    private static final int GENERATED_CAP = GENERATED_MAX + 8;

    private static final Pattern LETTER = Pattern.compile("\\p{L}");
    private static final Pattern CLI_NOISE = Pattern.compile(
            "/login|logged in|api error|rate limit|usage limit|limit reached|credit balance|overloaded|invalid api key|please run",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PREFIX = Pattern.compile("^[\"'*#\\s]*(?:제목|title)\\s*[:：]\\s*", Pattern.CASE_INSENSITIVE);
    private static final Pattern LEADING_DECOR = Pattern.compile("^[\"'「『“‘*#\\s]+");
    private static final Pattern TRAILING_DECOR = Pattern.compile("[\"'」』”’*.\\s]+$");

    private SessionTitles() {
    }

    /** 첫 말의 앞 {@value #TITLE_MAX}자를 한 줄로 — 잘랐으면 "…" 를 붙인다. 말이 비었으면 빈 글. */
    public static String fromFirstWords(String text) {
        String t = oneLine(PersonTags.plain(text));
        return t.length() > TITLE_MAX ? t.substring(0, TITLE_MAX) + "…" : t;
    }

    /** 사람이 정한 제목 — 한 줄로, {@value #TITLE_MAX}자에서 자른다. */
    public static String chosen(String title) {
        String t = oneLine(title);
        return t.length() > TITLE_MAX ? t.substring(0, TITLE_MAX) : t;
    }

    /** LLM 이 지은 제목에서 한 줄만 — 머리말·따옴표·마침표를 걷고, 글자가 없거나 오류 문구면 빈 글. 상한을 넘으면 말줄임. */
    public static String cleanGenerated(String raw) {
        if (raw == null) {
            return "";
        }
        String line = "";
        for (String l : raw.split("\\r\\n|\\n|\\r|\\u2028|\\u2029|\\u000B|\\u000C|\\u0085")) {
            if (!l.isBlank()) {
                line = l.strip();
                break;
            }
        }
        line = PREFIX.matcher(line).replaceFirst("");
        line = LEADING_DECOR.matcher(line).replaceFirst("");
        line = TRAILING_DECOR.matcher(line).replaceFirst("");
        if (!LETTER.matcher(line).find() || CLI_NOISE.matcher(line).find()) {
            return "";
        }
        if (line.length() > GENERATED_CAP) {
            line = line.substring(0, GENERATED_CAP).strip() + "…";
        }
        return line;
    }

    private static String oneLine(String text) {
        return text == null ? "" : text.strip().replaceAll("\\s*\\R\\s*", " ");
    }
}
