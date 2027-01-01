package com.daquv.quviagent.store;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 에이전트가 한 답 안에서 말풍선을 나누는 표시 {@code [[new_bubble]]}. 저장한 답과 대화 화면으로 가는 답은 표시를 지닌 채 하나이고, 나누는
 * 것은 화면이다. 글로 쓰는 다른 곳은 모두 {@link #joined} 를 거친다.
 *
 * <p>quring-web {@code answer-bubbles.ts} 와 같은 규칙이다 — 둘은 함께 바꾼다.
 */
public final class AnswerBubbles {

    public static final String MARK = "[[new_bubble]]";

    private static final Pattern FENCE = Pattern.compile("^\\s*(`{3,}|~{3,})(.*)$");
    private static final Pattern DECORATION = Pattern.compile("[\\s`*_]");
    private static final String BARE_MARK = bare(MARK);

    private AnswerBubbles() {
    }

    /** 표시 자리를 빈 줄로 바꾼 글. 표시가 없으면 받은 그대로다. 코드 안의 같은 글자는 글이다. */
    public static String joined(String text) {
        if (text == null || !text.contains(MARK)) {
            return text;
        }
        List<StringBuilder> bubbles = new ArrayList<>(List.of(new StringBuilder()));
        String fence = null;
        for (String line : text.split("\n", -1)) {
            Matcher mark = FENCE.matcher(line);
            boolean fenceLine = mark.matches();
            List<String> parts = fence != null || fenceLine ? List.of(line) : cut(line);
            if (fenceLine && fence == null) {
                fence = mark.group(1);
            } else if (fenceLine && mark.group(1).startsWith(fence) && mark.group(2).isBlank()) {
                fence = null;
            }
            bubbles.get(bubbles.size() - 1).append(parts.get(0)).append('\n');
            parts.stream().skip(1).forEach(part -> bubbles.add(new StringBuilder(part).append('\n')));
        }
        if (bubbles.size() == 1) {
            return text;
        }
        return bubbles.stream().map(b -> b.toString().replaceFirst("^(?:[ \\t]*\n)+", "").stripTrailing())
                .filter(b -> !b.isBlank()).collect(Collectors.joining("\n\n"));
    }

    private static List<String> cut(String line) {
        if (!line.contains(MARK)) {
            return List.of(line);
        }
        if (bare(line).equals(BARE_MARK)) {
            return List.of("", "");
        }
        List<String> out = new ArrayList<>();
        int from = 0;
        for (int at = line.indexOf(MARK); at >= 0; at = line.indexOf(MARK, at + MARK.length())) {
            boolean insideCode = line.substring(0, at).chars().filter(c -> c == '`').count() % 2 == 1;
            if (!insideCode) {
                out.add(line.substring(from, at));
                from = at + MARK.length();
            }
        }
        out.add(line.substring(from));
        return out;
    }

    private static String bare(String line) {
        return DECORATION.matcher(line).replaceAll("");
    }
}
