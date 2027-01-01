package com.daquv.quviagent.support;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 글 속에서 한 사람을 가리키는 태그 — {@code [@이름](person:계정 "github_login: ada-gh")}. 사람을 정하는 것은 계정 id 이고 이름은 그때의
 * 표시 이름이다. 따옴표 안은 배포가 별칭으로 정한 속성의 값이고 없을 수 있다.
 *
 * <p>계약: 화면의 {@code session/chat/personTags.ts} 가 같은 모양을 읽는다 — 한쪽만 바꾸면 태그가 글자로 보인다.
 */
public final class PersonTags {

    public static final Pattern TAG = Pattern.compile(
            "\\[@([^\\[\\]\\n]{1,120})]\\(person:([^\\s()\"]{1,900})(?: \"([^\"\\n]*)\")?\\)");
    private static final int NAME_MAX = 120;

    private PersonTags() {
    }

    /** @param note 따옴표 안에 들 글. 비었으면 없다 */
    public static String of(String id, String name, String note) {
        String shown = name == null ? "" : name.replaceAll("[\\[\\]\\p{Cntrl}]+", " ").strip();
        if (shown.isEmpty()) {
            shown = id;
        }
        if (shown.length() > NAME_MAX) {
            shown = shown.substring(0, NAME_MAX);
        }
        String said = note == null ? "" : note.replaceAll("[\"\\p{Cntrl}]+", " ").strip();
        return "[@" + shown + "](person:" + encoded(id) + (said.isEmpty() ? "" : " \"" + said + "\"") + ")";
    }

    /** 태그를 {@code @이름} 으로 바꾼 글 — 제목·미리보기처럼 태그를 그리지 않는 자리에 쓴다. */
    public static String plain(String text) {
        return text == null || !text.contains("](person:") ? text : TAG.matcher(text).replaceAll("@$1");
    }

    /** 태그를 걷어 낸 글 — 글자로 친 {@code @이름} 만 남는다. */
    public static String without(String text) {
        return text.contains("](person:") ? TAG.matcher(text).replaceAll(" ") : text;
    }

    public static boolean names(String text, String id) {
        if (text == null || !text.contains(opening(id))) {
            return false;
        }
        String wanted = encoded(id);
        Matcher m = TAG.matcher(text);
        while (m.find()) {
            if (m.group(2).equals(wanted)) {
                return true;
            }
        }
        return false;
    }

    /** 그 사람의 태그라면 반드시 들어 있는 글자 — 저장된 글에서 찾을 때 쓴다. 다른 사람의 태그에도 들어 있을 수 있어 {@link #names} 로 다시 본다. */
    public static String opening(String id) {
        return "](person:" + encoded(id);
    }

    public static String idOf(Matcher tag) {
        return decoded(tag.group(2));
    }

    // 계정 id 가 태그의 문법(빈칸·괄호·따옴표)을 깨지 않게 한다. 흔한 id 와 메일은 그대로 읽힌다.
    private static String encoded(String id) {
        StringBuilder out = new StringBuilder();
        for (byte b : id.getBytes(StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xff);
            if (c < 0x80 && (Character.isLetterOrDigit(c) || "._@+-".indexOf(c) >= 0)) {
                out.append(c);
            } else {
                out.append('%').append(String.format("%02X", b & 0xff));
            }
        }
        return out.toString();
    }

    // URLDecoder 는 '+' 를 빈칸으로 바꾼다 — 메일에 드는 글자라 따로 푼다.
    private static String decoded(String raw) {
        if (raw.indexOf('%') < 0) {
            return raw;
        }
        try {
            return URLDecoder.decode(raw.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return raw;
        }
    }
}
