package com.daquv.quviagent.store;

import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 전할 것이 없다는 에이전트의 표시({@link SessionStore#NO_REPLY})를 글에서 알아본다. 이제 시키지 않는 {@link #RETIRED} 도 같은 표시로
 * 읽는다 — 앞의 답에서 그것을 본 에이전트는 계속 쓴다. 그 표시만 있는 줄이 표시다 — 꾸밈({@code **}·백틱·마침표)과
 * 대소문자는 달라도 되고, 문장 안에 든 같은 글자는 보통 글이다.
 */
public final class NoReplyMark {

    private static final String RETIRED = "NO_ACTION";
    // 답이 표시뿐이던 턴에 앱이 한때 세운 문장 — 새로 쓰지 않는다.
    private static final Set<String> ONCE_STOOD = Set.of("덧붙일 말이 없습니다.", "Nothing to add.");
    private static final String DECORATION = "`*_\"'“”‘’[]()<>.!。";

    private NoReplyMark() {
    }

    /** 표시만 있는 줄을 뺀 글. 그런 줄이 없으면 받은 그대로이고, 표시뿐이었으면 빈 글이다. */
    public static String without(String text) {
        if (text == null || text.lines().noneMatch(NoReplyMark::is)) {
            return text;
        }
        return text.lines().filter(line -> !is(line)).collect(Collectors.joining("\n")).strip();
    }

    /** 저장된 답에서 사람에게 보일 글 — 표시 자리에 앱이 세웠던 문장뿐인 답도 빈 글이다. */
    static String withoutStored(String text) {
        String rest = without(text);
        return rest != null && ONCE_STOOD.contains(rest.strip()) ? "" : rest;
    }

    static boolean is(String line) {
        return is(line, SessionStore.NO_REPLY) || is(line, RETIRED);
    }

    private static boolean is(String line, String mark) {
        String rest = undecorated(line);
        return rest.startsWith(mark) && undecorated(rest.substring(mark.length())).isEmpty();
    }

    /** 아직 끝나지 않은 이 줄이 표시가 될 수 있는가. */
    static boolean mayBecome(String line) {
        String rest = undecorated(line);
        return SessionStore.NO_REPLY.startsWith(rest) || RETIRED.startsWith(rest) || is(line);
    }

    // 앞의 꾸밈과 빈칸을 뺀 대문자 글.
    private static String undecorated(String line) {
        int at = 0;
        while (at < line.length() && (Character.isWhitespace(line.charAt(at)) || DECORATION.indexOf(line.charAt(at)) >= 0)) {
            at++;
        }
        return line.substring(at).toUpperCase(Locale.ROOT);
    }
}
