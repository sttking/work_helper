package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.exp.From;
import com.daquv.quvi.sqlast.exp.Join;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Where;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 원문을 <b>고칠 자리만</b> 고친다. 트리를 다시 SQL 로 찍지 않는다.
 *
 * <p>재작성을 재생성으로 하면 손대지 않은 부분까지 파서의 취향으로 다시 쓰인다 — 주석이 사라지고,
 * {@code NVL} 이 {@code COALESCE} 가 되고, 대소문자와 줄바꿈이 달라진다. 고객이 자기 SQL 로
 * 알아보지 못하는 문자열이 감사 로그에 남고, 그중 무엇이 <b>우리가 의도한 변경</b>인지 구분할 수
 * 없게 된다. 여기서는 편집한 구간 밖이 바이트 단위로 원문 그대로다.
 *
 * <p><b>계약</b>
 * <ul>
 *   <li>편집 구간은 <b>겹칠 수 없다</b>. 겹치면 {@link #apply()} 가 던진다 — 겹친 편집을
 *       임의 순서로 적용하면 문법이 깨진 SQL 이 조용히 나간다.</li>
 *   <li>대상 node 는 원문 구간을 알아야 한다({@link Expression#hasSpan()}). 손으로 조립한 node 는
 *       원문에 자리가 없으므로 편집 대상이 될 수 없다.</li>
 *   <li>같은 지점의 삽입은 <b>지시한 순서대로</b> 들어간다.</li>
 *   <li>한 번 쓰고 버린다. 스레드 안전하지 않다.</li>
 * </ul>
 */
public final class SqlRewrite {

    private record Edit(int start, int end, String text, int sequence) {
    }

    private final String sql;
    private final List<Edit> edits = new ArrayList<>();

    private SqlRewrite(String sql) {
        this.sql = sql;
    }

    public static SqlRewrite of(String sql) {
        return new SqlRewrite(sql);
    }

    /** 이 node 가 차지한 원문을 통째로 갈아 끼운다. */
    public SqlRewrite replace(Expression node, String replacement) {
        Expression at = requireSpan(node);
        edits.add(new Edit(at.start(), at.end(), replacement, edits.size()));
        return this;
    }

    /**
     * node 하나가 아니라 <b>원문의 구간</b>을 갈아 끼운다 — 목록처럼 여러 node 에 걸친 자리가
     * 대상일 때 쓴다({@code IN ('a', 'b')} 의 값 목록은 개수까지 바뀔 수 있다).
     *
     * <p>좌표를 직접 받으므로 {@link Expression#start()}·{@link Expression#end()} 에서 얻은
     * 값만 넘긴다 — 손으로 센 좌표는 편집을 엉뚱한 자리로 보낸다.
     */
    public SqlRewrite replaceRange(int start, int end, String replacement) {
        if (start < 0 || end < start || end > sql.length()) {
            throw new IllegalArgumentException("원문 밖의 구간이다: [" + start + "," + end + ")");
        }
        edits.add(new Edit(start, end, replacement, edits.size()));
        return this;
    }

    public SqlRewrite insertBefore(Expression node, String text) {
        Expression at = requireSpan(node);
        edits.add(new Edit(at.start(), at.start(), text, edits.size()));
        return this;
    }

    public SqlRewrite insertAfter(Expression node, String text) {
        Expression at = requireSpan(node);
        edits.add(new Edit(at.end(), at.end(), text, edits.size()));
        return this;
    }

    /** {@code prefix} + 이 node 의 원문 + {@code suffix}. */
    public SqlRewrite wrap(Expression node, String prefix, String suffix) {
        return insertBefore(node, prefix).insertAfter(node, suffix);
    }

    /**
     * 질의 <b>전체</b>를 감싼다 — 행 제한 감싸기가 이 형태다.
     *
     * <p>루트 node 의 구간을 쓰지 않는 이유: node 구간은 마지막으로 소비한 <b>토큰</b>에서 끝나므로
     * 꼬리 주석이 밖에 남는다. 그대로 감싸면 주석이 닫는 괄호 뒤로 밀려 나가 질의의 일부가 아니게
     * 된다. 끝의 세미콜론도 안에 들어가면 안 되므로 함께 뺀다.
     */
    public SqlRewrite wrapAll(String prefix, String suffix) {
        int begin = 0;
        while (begin < sql.length() && Character.isWhitespace(sql.charAt(begin))) {
            begin++;
        }
        int finish = sql.length();
        while (finish > begin && (Character.isWhitespace(sql.charAt(finish - 1)) || sql.charAt(finish - 1) == ';')) {
            finish--;
        }
        edits.add(new Edit(begin, begin, prefix, edits.size()));
        edits.add(new Edit(finish, finish, suffix, edits.size()));
        return this;
    }

    /**
     * 이 SELECT 의 WHERE 에 조건을 AND 로 더한다. 없으면 WHERE 절을 만든다.
     *
     * <p><b>기존 조건을 반드시 괄호로 감싼다.</b> {@code WHERE a OR b} 에 그냥 이어 붙이면
     * {@code a OR (b AND 조건)} 이 되어 — 문법은 맞고 결과만 틀린다. RLS 라면 조건이 걸리지 않은
     * 행이 새어 나가는 형태다.
     *
     * @param predicate 이미 SQL 로 쓰인 조건. 이 메서드가 다시 괄호로 감싼다.
     */
    public SqlRewrite andPredicate(Select select, String predicate) {
        Where where = select.where();
        if (where != null) {
            Expression condition = where.node("this");
            insertBefore(condition, "(");
            insertAfter(condition, ") AND (" + predicate + ")");
            return this;
        }
        Expression anchor = whereAnchor(select);
        return insertAfter(anchor, " WHERE (" + predicate + ")");
    }

    /**
     * WHERE 가 들어갈 자리 — FROM·JOIN 이 끝나는 지점. GROUP BY 앞이어야 하므로 소스 목록의
     * 끝을 잡는다. FROM 이 아예 없으면 투영의 끝이다.
     */
    private static Expression whereAnchor(Select select) {
        Expression last = null;
        From from = select.from();
        if (from != null) {
            last = from;
        }
        for (Expression join : select.joins()) {
            if (join instanceof Join && join.hasSpan() && (last == null || join.end() > last.end())) {
                last = join;
            }
        }
        if (last != null) {
            return last;
        }
        List<Expression> projections = select.projections();
        if (projections.isEmpty()) {
            throw new IllegalArgumentException("WHERE 를 넣을 자리를 찾지 못했다 — 투영도 소스도 없다");
        }
        return projections.get(projections.size() - 1);
    }

    /** 결과 문자열 안의 구간 [start, end). */
    public record Range(int start, int end) {
    }

    /** 아직 편집이 없으면 원문 그대로 돌아온다. */
    public String apply() {
        StringBuilder out = new StringBuilder(sql.length() + 64);
        int cursor = 0;
        for (Edit edit : ordered()) {
            if (edit.start() < cursor) {
                throw new IllegalStateException(
                        "편집 구간이 겹친다 — [" + edit.start() + "," + edit.end() + ") 가 " + cursor + " 뒤에 있어야 한다: "
                                + preview(edit));
            }
            out.append(sql, cursor, edit.start()).append(edit.text());
            cursor = edit.end();
        }
        return out.append(sql, cursor, sql.length()).toString();
    }

    /**
     * 편집이 넣은 텍스트가 {@link #apply()} 결과에서 차지한 구간들(앞에서부터) — 이 구간 밖은 원문이다.
     * {@link #apply()} 가 던질 편집(겹침)이면 결과가 뜻이 없다.
     */
    public List<Range> insertedRanges() {
        List<Range> out = new ArrayList<>();
        int shift = 0;
        for (Edit edit : ordered()) {
            int start = edit.start() + shift;
            out.add(new Range(start, start + edit.text().length()));
            shift += edit.text().length() - (edit.end() - edit.start());
        }
        return out;
    }

    private List<Edit> ordered() {
        List<Edit> ordered = new ArrayList<>(edits);
        ordered.sort(Comparator.comparingInt(Edit::start)
                .thenComparingInt(Edit::end)
                .thenComparingInt(Edit::sequence));
        return ordered;
    }

    public boolean isEmpty() {
        return edits.isEmpty();
    }

    private String preview(Edit edit) {
        int from = Math.max(0, edit.start() - 20);
        int to = Math.min(sql.length(), edit.end() + 20);
        return "…" + sql.substring(from, to).replaceAll("\\s+", " ") + "…";
    }

    private static Expression requireSpan(Expression node) {
        if (node == null || !node.hasSpan()) {
            throw new IllegalArgumentException(
                    "원문 구간이 없는 node 는 편집할 수 없다: " + (node == null ? "null" : node.kind()));
        }
        return node;
    }
}
