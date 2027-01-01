package com.daquv.quvi.service.sl;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Semantic Layer description 안의 인용 — {@code [[Table]]}·{@code [[Table.column]]}. 설명이 테이블·컬럼을
 * 가리키는 자리를 글자로 드러내, rename 이 그 자리만 고쳐 쓰고 검사가 인용 없는 언급을 집어낼 수 있게 한다.
 *
 * <p>인용 안에는 id 가 아니라 이름을 쓴다 — 사람이 읽는 글이라 이름이어야 알아본다. 그 대가로 rename 이
 * 인용을 다시 써야 하고({@link #renameTable}·{@link #renameColumn}), 삭제된 대상을 가리키는 인용은
 * 검사({@link DescriptionCitationChecker})가 잡는다.
 *
 * <p>함정: LLM 이 읽는 자리에는 {@link #strip} 을 거친 글을 싣는다. 괄호는 저작용 표지라 그대로 실으면
 * 토큰만 늘리고, 저작 표면(console·operator tool 의 조회 도구)에서 벗기면 읽고 고쳐 쓰는 순간 인용이 사라진다.
 */
public final class DescriptionCitations {

    private static final Pattern CITATION = Pattern.compile("\\[\\[([^\\[\\]\\r\\n]+)]]");

    private DescriptionCitations() {
    }

    /** {@code start}·{@code end} 는 괄호까지 포함한 원문 구간, {@code target} 은 괄호 안을 trim 한 것. */
    public record Citation(int start, int end, String target) {}

    public static List<Citation> parse(String text) {
        if (text == null || text.isEmpty()) return List.of();
        List<Citation> out = new ArrayList<>();
        Matcher m = CITATION.matcher(text);
        while (m.find()) {
            String target = m.group(1).trim();
            if (!target.isEmpty()) out.add(new Citation(m.start(), m.end(), target));
        }
        return out;
    }

    public static boolean hasCitation(String text) {
        return text != null && CITATION.matcher(text).find();
    }

    /** 테이블 자리가 {@code tableKeys} 중 하나인 인용({@code [[T]]}·{@code [[T.col]]})이 있는가. */
    public static boolean citesTable(String text, Collection<String> tableKeys) {
        for (Citation c : parse(text)) {
            String lower = c.target().toLowerCase(Locale.ROOT);
            for (String key : tableKeys) {
                if (key == null || key.isBlank()) continue;
                String k = key.toLowerCase(Locale.ROOT);
                if (lower.equals(k) || lower.startsWith(k + ".")) return true;
            }
        }
        return false;
    }

    /** {@code [[T.col]]} 중 T 가 {@code tableKeys}, col 이 {@code columnKeys} 중 하나인 인용이 있는가. */
    public static boolean citesColumn(String text, Collection<String> tableKeys, Collection<String> columnKeys) {
        for (Citation c : parse(text)) {
            for (String mk : tableKeys) {
                if (mk == null || mk.isBlank()) continue;
                for (String ek : columnKeys) {
                    if (ek == null || ek.isBlank()) continue;
                    if (c.target().equalsIgnoreCase(mk + "." + ek)) return true;
                }
            }
        }
        return false;
    }

    /** 인용 괄호를 벗겨 이름만 남긴다. 인용이 없으면 같은 문자열을 돌려준다. */
    public static String strip(String text) {
        if (text == null || text.indexOf("[[") < 0) return text;
        return rewrite(text, target -> target, false);
    }

    /**
     * 인용 구간을 같은 길이의 공백으로 지운 글 — 인용 밖에서 이름을 찾을 때 쓴다. 위치가 원문과 같아야
     * 앞뒤 글자로 낱말 경계를 판정할 수 있다.
     */
    static String blankCitations(String text) {
        if (text == null || text.indexOf("[[") < 0) return text;
        StringBuilder sb = new StringBuilder(text);
        for (Citation c : parse(text)) {
            for (int i = c.start(); i < c.end(); i++) sb.setCharAt(i, ' ');
        }
        return sb.toString();
    }

    /**
     * semantic table rename — 테이블 자리가 {@code oldName} 인 인용({@code [[OLD]]}·{@code [[OLD.col]]})을 새 이름으로.
     * 대소문자는 가리지 않는다(SQL 식별자와 같은 규칙). 바뀐 것이 없으면 같은 문자열을 돌려준다.
     */
    public static String renameTable(String text, String oldName, String newName) {
        if (text == null || oldName == null || newName == null || text.indexOf("[[") < 0) return text;
        String oldLower = oldName.toLowerCase(Locale.ROOT);
        return rewrite(text, target -> {
            String lower = target.toLowerCase(Locale.ROOT);
            if (lower.equals(oldLower)) return newName;
            if (lower.startsWith(oldLower + ".")) return newName + target.substring(oldName.length());
            return null;
        }, true);
    }

    /**
     * semantic column rename — 테이블 자리가 {@code tableKeys} 중 하나이고 컬럼 자리가 {@code oldName} 인 인용만.
     * 다른 테이블의 같은 이름 컬럼은 건드리지 않는다. {@code tableKeys} 에는 그 semantic table 의 이름과 물리
     * 테이블 이름을 함께 넘긴다 — 인용은 어느 쪽으로도 쓸 수 있다.
     */
    public static String renameColumn(String text, Collection<String> tableKeys, String oldName, String newName) {
        if (text == null || oldName == null || newName == null || text.indexOf("[[") < 0) return text;
        String suffix = "." + oldName.toLowerCase(Locale.ROOT);
        return rewrite(text, target -> {
            String lower = target.toLowerCase(Locale.ROOT);
            if (!lower.endsWith(suffix)) return null;
            String tablePart = target.substring(0, target.length() - suffix.length());
            for (String key : tableKeys) {
                if (key != null && key.equalsIgnoreCase(tablePart)) return tablePart + "." + newName;
            }
            return null;
        }, true);
    }

    /**
     * expression·join rename — 대상이 {@code oldName} 인 인용({@code [[OLD]]})을 새 이름으로. 이름은 대소문자까지
     * 같아야 한다(Expression·Join 이름의 동일성 규칙). 바뀐 것이 없으면 같은 문자열을 돌려준다.
     */
    public static String renameName(String text, String oldName, String newName) {
        if (text == null || oldName == null || newName == null || text.indexOf("[[") < 0) return text;
        return rewrite(text, target -> target.equals(oldName) ? newName : null, true);
    }

    /** 대상이 정확히 {@code name} 인 인용이 있는가. */
    public static boolean citesName(String text, String name) {
        if (name == null) return false;
        for (Citation c : parse(text)) {
            if (c.target().equals(name)) return true;
        }
        return false;
    }

    /** 대상이 {@code names} 중 하나와 정확히 같은 인용이 있는가. */
    public static boolean citesAnyName(String text, Set<String> names) {
        if (names.isEmpty()) return false;
        for (Citation c : parse(text)) {
            if (names.contains(c.target())) return true;
        }
        return false;
    }

    /** {@code replace} 가 null 을 돌려준 인용은 원문 그대로 둔다. {@code keepBrackets} 가 false 면 바꾼 값을 괄호 없이 넣는다. */
    private static String rewrite(String text, UnaryOperator<String> replace, boolean keepBrackets) {
        Matcher m = CITATION.matcher(text);
        StringBuilder sb = new StringBuilder(text.length());
        int last = 0;
        boolean changed = false;
        while (m.find()) {
            String target = m.group(1).trim();
            String replaced = target.isEmpty() ? null : replace.apply(target);
            sb.append(text, last, m.start());
            if (replaced == null) {
                sb.append(m.group());
            } else {
                sb.append(keepBrackets ? "[[" + replaced + "]]" : replaced);
                changed = true;
            }
            last = m.end();
        }
        if (!changed) return text;
        sb.append(text, last, text.length());
        return sb.toString();
    }
}
