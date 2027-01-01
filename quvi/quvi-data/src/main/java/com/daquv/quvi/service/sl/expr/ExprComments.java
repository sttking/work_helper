package com.daquv.quvi.service.sl.expr;

import com.daquv.quvi.service.sl.DescriptionCitations;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Expression·Join 의 expr 안 {@code /* *}{@code /} 주석 — 그 SQL 조각의 설명이 사는 자리.
 *
 * <p>문자열 리터럴({@code '..'})·인용 식별자({@code ".."}·{@code [..]}·{@code `..`}) 안의 {@code /*} 는 주석이
 * 아니다({@code LIKE '%/*%'}). 닫히지 않은 {@code /*} 는 주석으로 보지 않고 원문 그대로 둔다. {@code --}
 * 주석은 설명으로 읽지 않는다 — 한 줄 주석은 expr 이 다른 SQL 에 이어 붙을 때 뒤쪽 조건까지 지우므로
 * 저장 단계가 {@link #hasLineComment} 로 거부한다.
 *
 * <p><b>주석의 경계는 SQL 파서(sqlast 토크나이저)와 같게 긋는다</b> — 블록 주석은 겹치고({@code /* a /* b *}{@code / c *}{@code /}
 * 가 한 덩어리), {@code --} 줄 안의 {@code /*} 는 주석을 열지 않는다. 경계가 갈리면 여기서 설명으로 읽은 글을
 * 파서는 SQL 로 읽는다.
 */
public final class ExprComments {

    // DescriptionCitations 의 인용 모양과 같다 — 괄호 안에 괄호·줄바꿈이 없다.
    private static final Pattern CITATION_AT = Pattern.compile("\\[\\[[^\\[\\]\\r\\n]+]]");

    private ExprComments() {
    }

    /** 문자열 리터럴·인용 식별자·{@code /* *}{@code /} 주석 밖에 {@code --} 한 줄 주석이 있으면 true. null 이면 false. */
    public static boolean hasLineComment(String expr) {
        if (expr == null || expr.indexOf("--") < 0) return false;
        int n = expr.length();
        int i = 0;
        while (i < n) {
            char c = expr.charAt(i);
            if (c == '\'' || c == '"' || c == '`' || c == '[') {
                i = quotedEnd(expr, i);
            } else if (c == '/' && i + 1 < n && expr.charAt(i + 1) == '*') {
                int end = blockEnd(expr, i);
                if (end < 0) return false;
                i = end;
            } else if (c == '-' && i + 1 < n && expr.charAt(i + 1) == '-') {
                return true;
            } else {
                i++;
            }
        }
        return false;
    }

    /** 주석을 공백 하나로 바꿔 뗀 SQL. 앞뒤 공백은 다듬고, 주석이 없으면 원문(null 이면 null). */
    public static String strip(String expr) {
        if (expr == null || expr.indexOf("/*") < 0) return expr;
        StringBuilder out = new StringBuilder(expr.length());
        scan(expr, (start, end) -> {
            out.append(' ');
        }, out);
        return out.toString().trim();
    }

    /** 주석·문자열 리터럴·인용 식별자를 공백 하나씩으로 바꾼 SQL — 글자 패턴으로 SQL 의 뼈대만 찾을 때 쓴다. null 이면 null. */
    public static String skeleton(String expr) {
        if (expr == null) return null;
        StringBuilder out = new StringBuilder(expr.length());
        int n = expr.length();
        int i = 0;
        while (i < n) {
            char c = expr.charAt(i);
            if (c == '\'' || c == '"' || c == '`' || c == '[') {
                i = quotedEnd(expr, i);
                out.append(' ');
            } else if (c == '-' && i + 1 < n && expr.charAt(i + 1) == '-') {
                i = lineEnd(expr, i);
                out.append(' ');
            } else if (c == '/' && i + 1 < n && expr.charAt(i + 1) == '*') {
                int end = blockEnd(expr, i);
                if (end < 0) {
                    out.append(expr, i, n);
                    break;
                }
                i = end;
                out.append(' ');
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    /** 주석 본문을 줄바꿈으로 이은 글. 주석이 없으면 빈 문자열. */
    public static String extract(String expr) {
        if (expr == null || expr.indexOf("/*") < 0) return "";
        StringBuilder out = new StringBuilder();
        scan(expr, (start, end) -> {
            String body = expr.substring(start + 2, end - 2).trim();
            if (body.startsWith("+")) body = body.substring(1).trim();
            if (body.isEmpty()) return;
            if (out.length() > 0) out.append('\n');
            out.append(body);
        }, null);
        return out.toString();
    }

    /** 각 주석의 본문(표지 안쪽 글)을 {@code rewrite} 가 돌려준 글로 바꾼다. 주석 밖의 SQL 은 그대로다. */
    public static String rewriteComments(String expr, UnaryOperator<String> rewrite) {
        if (expr == null || expr.indexOf("/*") < 0) return expr;
        StringBuilder out = new StringBuilder(expr.length());
        scan(expr, (start, end) -> {
            String inner = expr.substring(start + 2, end - 2);
            String next = rewrite.apply(inner);
            out.append("/*").append(next == null ? inner : next).append("*/");
        }, out);
        return out.toString();
    }

    /**
     * 맨 앞 주석 한 덩어리를 {@code header} 로 바꾼다. 맨 앞이 주석이 아니면 그 앞에 새 주석을 붙인다.
     * {@code header} 안의 주석 끝 표지는 글자 사이를 띄워 주석이 일찍 닫히지 않게 한다.
     */
    public static String withHeader(String expr, String header) {
        String body = expr == null ? "" : expr;
        int lead = 0;
        while (lead < body.length() && Character.isWhitespace(body.charAt(lead))) lead++;
        if (body.startsWith("/*", lead)) {
            int close = body.indexOf("*/", lead + 2);
            if (close >= 0) {
                body = body.substring(close + 2).stripLeading();
            }
        } else {
            body = body.stripLeading();
        }
        if (header == null || header.isBlank()) return body;
        // 여는 표지도 띄운다 — 주석은 겹치므로 header 안의 /* 하나가 닫는 표지를 먹어 뒤 SQL 까지 주석이 된다.
        return "/* " + header.strip().replace("*/", "* /").replace("/*", "/ *") + " */\n" + body;
    }

    /**
     * 같은 expression 을 서로 다른 표면에서 짚는 비교 키 — 인용 괄호({@code [[이름]]})만 벗긴 expr 이다.
     * 저작 표면은 인용 원문을, NL2SQL agent 표면은 괄호를 벗긴 글을 내므로 Retrieval 의 선별·scope 판정이 어느 쪽 글로
     * 짚어도 같은 항목을 가리키려면 키가 하나여야 한다.
     */
    public static String keyOf(String expr) {
        return rewriteComments(expr, DescriptionCitations::strip);
    }

    /** 주석 본문을 한 글로 — 설명을 읽는 쪽(Retrieval 색인·인용 검증)이 쓴다. 주석이 없으면 null. */
    public static String text(String expr) {
        String comments = extract(expr);
        return comments.isEmpty() ? null : comments;
    }

    /**
     * 주석·문자열 밖에 놓인 첫 인용({@code [[..]]})의 원문. 없으면 null.
     *
     * <p>인용은 주석 속 설명의 표지라 SQL 본문에서는 뜻이 없다. 대괄호를 식별자 인용으로 쓰는 방언은
     * {@code [[}을 닫히지 않은 인용으로, 나머지 방언은 배열로 읽어 — 하나는 이유를 알 수 없는 파싱 실패,
     * 하나는 실행에서 깨질 SQL 의 저장이 된다.
     */
    public static String citationOutsideComments(String expr) {
        if (expr == null || expr.indexOf("[[") < 0) return null;
        int n = expr.length();
        int i = 0;
        while (i < n) {
            char c = expr.charAt(i);
            if (c == '\'' || c == '"' || c == '`') {
                i = quotedEnd(expr, i);
            } else if (c == '-' && i + 1 < n && expr.charAt(i + 1) == '-') {
                i = lineEnd(expr, i);
            } else if (c == '/' && i + 1 < n && expr.charAt(i + 1) == '*') {
                int end = blockEnd(expr, i);
                if (end < 0) return null;
                i = end;
            } else if (c == '[' && expr.startsWith("[[", i)) {
                Matcher m = CITATION_AT.matcher(expr).region(i, n);
                if (m.lookingAt()) return m.group();
                i += 2;
            } else {
                i++;
            }
        }
        return null;
    }

    /**
     * 끝까지 닫히지 않은 블록 주석이 있는가. 파서는 그 뒤를 조용히 주석으로 삼키므로 파싱은 통과하지만, 이 조각이
     * 다른 SQL 에 이어 붙으면 뒤쪽 SQL 이 모두 주석이 된다.
     */
    public static boolean hasUnclosedComment(String expr) {
        if (expr == null || expr.indexOf("/*") < 0) return false;
        int n = expr.length();
        int i = 0;
        while (i < n) {
            char c = expr.charAt(i);
            if (c == '\'' || c == '"' || c == '`' || c == '[') {
                i = quotedEnd(expr, i);
            } else if (c == '-' && i + 1 < n && expr.charAt(i + 1) == '-') {
                i = lineEnd(expr, i);
            } else if (c == '/' && i + 1 < n && expr.charAt(i + 1) == '*') {
                int end = blockEnd(expr, i);
                if (end < 0) return true;
                i = end;
            } else {
                i++;
            }
        }
        return false;
    }

    private interface CommentVisitor {
        /** [start, end) 는 {@code /*} 부터 {@code *}{@code /} 까지. */
        void onComment(int start, int end);
    }

    /** {@code copyTo} 가 있으면 주석이 아닌 글자를 그 순서대로 옮겨 담는다. */
    private static void scan(String s, CommentVisitor visitor, StringBuilder copyTo) {
        int n = s.length();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (c == '\'' || c == '"' || c == '`' || c == '[') {
                int end = quotedEnd(s, i);
                if (copyTo != null) copyTo.append(s, i, end);
                i = end;
            } else if (c == '-' && i + 1 < n && s.charAt(i + 1) == '-') {
                int end = lineEnd(s, i);
                if (copyTo != null) copyTo.append(s, i, end);
                i = end;
            } else if (c == '/' && i + 1 < n && s.charAt(i + 1) == '*') {
                int end = blockEnd(s, i);
                if (end < 0) {
                    if (copyTo != null) copyTo.append(s, i, n);
                    return;
                }
                visitor.onComment(i, end);
                i = end;
            } else {
                if (copyTo != null) copyTo.append(c);
                i++;
            }
        }
    }

    /** {@code from} 의 {@code /*} 가 연 주석이 (겹친 것까지) 닫힌 다음 위치. 닫히지 않았으면 -1. */
    private static int blockEnd(String s, int from) {
        int n = s.length();
        int depth = 1;
        int i = from + 2;
        while (i < n) {
            if (s.charAt(i) == '/' && i + 1 < n && s.charAt(i + 1) == '*') {
                depth++;
                i += 2;
            } else if (s.charAt(i) == '*' && i + 1 < n && s.charAt(i + 1) == '/') {
                i += 2;
                if (--depth == 0) return i;
            } else {
                i++;
            }
        }
        return -1;
    }

    /** {@code --} 가 연 줄 주석이 끝나는 위치(줄바꿈 글자 자리, 없으면 문자열 끝). */
    private static int lineEnd(String s, int from) {
        int nl = s.indexOf('\n', from);
        return nl < 0 ? s.length() : nl;
    }

    /** 여는 따옴표 위치 {@code from} 의 인용이 끝난 다음 위치. 닫히지 않았으면 문자열 끝. */
    private static int quotedEnd(String s, int from) {
        char open = s.charAt(from);
        char close = open == '[' ? ']' : open;
        int n = s.length();
        int i = from + 1;
        while (i < n) {
            if (s.charAt(i) == close) {
                // 같은 따옴표를 두 번 쓰면 따옴표 글자다('' · "" · ``). 대괄호는 제외한다 — ]] 로 끝나는 배열
                // 리터럴(ARRAY[[1,2],[3,4]])이 흔하고, 그 뒤의 주석이 따옴표 안으로 삼켜지는 쪽이 더 나쁘다.
                if (open != '[' && i + 1 < n && s.charAt(i + 1) == close) {
                    i += 2;
                    continue;
                }
                return i + 1;
            }
            i++;
        }
        return n;
    }
}
