package com.daquv.quvi.service.federation.federationsql;

import com.daquv.quvi.sqlast.ParseException;
import com.daquv.quvi.sqlast.dialect.Dialect;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * source 를 걸치는 한 문장(Gold·수집 쿼리)을 추출 조각과 조합 문장으로 나눈다 — 조각은 semantic table 을 읽는 <b>가장 바깥 범위</b>
 * (최상위 CTE 본문이거나 괄호로 싼 서브쿼리)이고, 그 범위가 한 source 만 읽을 때 조각이 된다. 한 범위가 둘 이상의
 * source 를 읽으면 그 안의 서브쿼리로 내려간다.
 *
 * <p>방언을 모르는 채로 나눈다 — 조각마다 방언이 다를 수 있어 문장 전체를 한 방언으로 파싱하는 것이
 * 이 단계의 전제를 깬다. 그래서 파서가 아니라 따옴표·주석·괄호만 아는 토큰 분할을 쓰고, 조각이 읽는
 * semantic table 은 토큰 이름을 semantic table 이름 집합과 대조해 거칠게 잡는다. 정밀한 해소는 조각이 자기 source 의
 * 방언으로 파싱되는 단계가 한다.
 *
 * <p>함정: 따옴표 규칙은 표준 SQL 에 PostgreSQL 의 {@code E'…'}·달러 인용과 Oracle 의 {@code q'[…]'} 만
 * 더했다. MySQL 의 역슬래시 이스케이프, SQL Server 의 대괄호 식별자, BigQuery 의 {@code #} 주석·삼중 따옴표는
 * 읽지 않는다 — 그 표기가 조각 안에 있으면 경계를 잘못 잡을 수 있다. 문장 전체가 한 방언임을 아는 호출자는
 * 방언을 넘겨 그 방언의 토크나이저로 나눈다. 바깥 문장의 열을 참조하는 상관 서브쿼리는 떼어 내면 열을 잃으므로
 * 조각으로 나가지 못한다.
 */
public final class StatementSplitter {

    private StatementSplitter() {
    }

    /**
     * @param sql    괄호 안 본문 그대로 — 그 source 의 방언으로 쓴 SELECT
     * @param scalar 값 하나를 쓰는 자리(스칼라 서브쿼리)에서 뗀 조각인가 — 그 자리는 한 행까지만 받는다
     */
    public record Fragment(String name, String sql, Set<String> semanticTables, boolean scalar) {

        public Fragment(String name, String sql, Set<String> semanticTables) {
            this(name, sql, semanticTables, false);
        }
    }

    /** @param assemblySql 조각 CTE 를 뺀 나머지 — 조각 이름을 적재된 표로 읽는다 */
    public record Plan(List<Fragment> fragments, String assemblySql) {

        /**
         * 조각마다 {@code body} 가 준 본문을 조각 이름의 CTE 로 조합 문장 앞에 두어 한 문장으로 다시 쓴다. 조합 문장은 고치지
         * 않으므로, 다시 나누면 같은 이름의 조각과 같은 조합 문장이 된다.
         */
        public String compose(Function<Fragment, String> body) {
            List<String> ctes = new ArrayList<>();
            for (Fragment f : fragments) {
                ctes.add(cteName(f.name()) + " AS (\n" + body.apply(f) + "\n)");
            }
            String head = String.join(",\n", ctes);
            // 남은 CTE 는 조각을 읽을 수 있어 조각 뒤에 둔다 — 조각은 다른 CTE 를 읽지 못하므로 거꾸로 짚을 일은 없다.
            if (assemblySql.regionMatches(true, 0, "with ", 0, 5)) {
                return "WITH " + head + ",\n" + assemblySql.substring(5).stripLeading();
            }
            return "WITH " + head + "\n" + assemblySql;
        }

        // 따옴표를 벗긴 이름이 맨 식별자가 아니면 다시 싼다 — 조합 문장은 따옴표 친 원래 표기로 그 이름을 읽는다.
        private static String cteName(String name) {
            return name.matches("[A-Za-z_][A-Za-z0-9_]*") ? name : "\"" + name.replace("\"", "\"\"") + "\"";
        }
    }

    private enum Kind { WORD, QUOTED, SYMBOL, LITERAL }

    /**
     * 이 낱말 바로 뒤의 괄호 서브쿼리는 여러 행을 받는다 — {@code as}·{@code materialized} 는 서브쿼리 안 CTE 의 본문이다.
     * {@code from} 은 FROM 절을 열 때만 여러 행을 받으므로 여기 넣지 않고 {@link Splitting#opensFromClause} 로 가린다.
     */
    private static final List<String> MANY_ROWS_AFTER = List.of(
            "join", "lateral", "in", "exists", "any", "all", "some", "array",
            "union", "intersect", "except", "minus", "as", "materialized");

    /** FROM 목록이 아닌 쉼표 목록을 여는 절 머리 — 쉼표 앞으로 거슬러 이것을 먼저 만나면 FROM 목록이 아니다. */
    private static final List<String> CLAUSE_HEADS = List.of(
            "select", "where", "having", "by", "qualify", "window", "values", "set", "returning", "limit");

    /** 표준 객체 이름이면서 SQL 예약어인 낱말 — 따옴표 없이 쓰면 table 자리에서만 table 이다. */
    private static final Set<String> KEYWORD_NAMES = Set.of("case", "group", "order");

    private record Token(Kind kind, String text, int start, int end) {

        boolean isWord(String w) {
            return kind == Kind.WORD && text.equalsIgnoreCase(w);
        }

        boolean isSymbol(char c) {
            return kind == Kind.SYMBOL && text.charAt(0) == c;
        }

        String ident() {
            return text.toLowerCase(Locale.ROOT);
        }
    }

    private record Cte(String name, int start, int bodyStart, int bodyEnd, int end, boolean hasColumnList) {
    }

    /** 원문의 {@code [start,end)} 를 {@code text} 로 바꾼다 — 서브쿼리 조각이 있던 자리를 적재 이름으로 읽게 한다. */
    private record Replacement(int start, int end, String text) {
    }

    /**
     * @param semanticTableNames semantic table 논리명과 물리 테이블명 — 대소문자를 가리지 않는다
     * @return 읽는 범위 중 semantic table 을 읽는 것이 없으면 비어 있다(나눌 것이 없다)
     * @throws IllegalArgumentException 나눌 모양이 아닐 때 — 메시지가 곧 작성자에게 가는 사유다
     */
    public static Optional<Plan> split(String sql, Set<String> semanticTableNames) {
        return split(sql, semanticTableNames, semanticTables -> true);
    }

    /**
     * @param oneSource 이 semantic table 들이 한 source 에 있는가 — 아니면 그 범위는 조각이 못 되고 안쪽 서브쿼리로 내려간다
     */
    public static Optional<Plan> split(String sql, Set<String> semanticTableNames, Predicate<Set<String>> oneSource) {
        return split(sql, semanticTableNames, oneSource, null);
    }

    /** @param dialect 문장 전체의 방언 — {@code null} 이면 방언을 모르는 채로 나눈다 */
    public static Optional<Plan> split(String sql, Set<String> semanticTableNames, Predicate<Set<String>> oneSource,
                                       Dialect dialect) {
        if (sql == null || sql.isBlank()) {
            return Optional.empty();
        }
        List<Token> tokens = dialect == null ? tokenize(sql) : tokenize(sql, dialect);
        if (tokens.isEmpty()) {
            return Optional.empty();
        }
        Splitting run = new Splitting(sql, tokens, lower(semanticTableNames), oneSource);
        int[] mainStart = {tokens.get(0).start()};
        List<Cte> ctes = tokens.get(0).isWord("with") ? parseCtes(tokens, mainStart) : List.of();

        List<String> kept = new ArrayList<>();
        for (Cte cte : ctes) {
            Set<String> read = tablesRead(tokens, cte.bodyStart(), cte.bodyEnd(), run.semanticTables);
            boolean readsCte = readsAny(tokens, cte.bodyStart(), cte.bodyEnd(), run.cteNames);
            if (!read.isEmpty() && readsCte) {
                throw new IllegalArgumentException("CTE '" + cte.name() + "' 이(가) table 과 다른 CTE 를 함께 읽습니다."
                        + " table 을 읽는 CTE 는 다른 CTE 를 읽을 수 없습니다.");
            }
            if (!read.isEmpty() && oneSource.test(read)) {
                if (run.semanticTables.contains(cte.name().toLowerCase(Locale.ROOT))) {
                    throw new IllegalArgumentException("조각 이름 '" + cte.name()
                            + "' 이(가) table 이름과 같습니다. 다른 이름을 쓰세요.");
                }
                if (cte.hasColumnList()) {
                    throw new IllegalArgumentException("table 을 읽는 CTE '" + cte.name()
                            + "' 에는 컬럼 목록을 쓸 수 없습니다. SELECT 의 별칭으로 이름을 정하세요.");
                }
                run.fragments.add(new Fragment(cte.name(), sql.substring(cte.bodyStart(), cte.bodyEnd()).trim(), read));
            } else {
                if (!read.isEmpty()) {
                    run.claimSubqueries(cte.bodyStart(), cte.bodyEnd());
                    run.requireNoDirectRead(cte.bodyStart(), cte.bodyEnd(), "CTE '" + cte.name() + "'");
                }
                kept.add(run.apply(cte.start(), cte.end()));
            }
            run.cteNames.add(cte.name().toLowerCase(Locale.ROOT));
        }

        int mainEnd = tokens.get(tokens.size() - 1).isSymbol(';')
                ? tokens.get(tokens.size() - 1).start() : sql.length();
        run.claimSubqueries(mainStart[0], mainEnd);
        if (run.fragments.isEmpty()) {
            return Optional.empty();
        }
        if (!run.directReads(mainStart[0], mainEnd).isEmpty()) {
            throw new IllegalArgumentException("조합 문장이 table 을 직접 읽습니다."
                    + " table 은 CTE 나 서브쿼리 안에서 읽고, 바깥 문장은 그 이름만 읽으세요.");
        }
        String main = run.apply(mainStart[0], mainEnd).trim();
        String assembly = kept.isEmpty() ? main : "WITH " + String.join(", ", kept) + " " + main;
        return Optional.of(new Plan(List.copyOf(run.fragments), assembly));
    }

    /**
     * 문장이 이름으로 짚는 것 중 {@code wanted} 에 드는 것 — 문장의 최상위 CTE 가 정의한 이름은 뺀다. 따옴표·주석 안은 보지
     * 않는다. 글자를 읽지 못하면 비어 있다.
     */
    public static Set<String> namesRead(String sql, Predicate<String> wanted) {
        if (sql == null || sql.isBlank()) {
            return Set.of();
        }
        List<Token> tokens;
        try {
            tokens = tokenize(sql);
        } catch (IllegalArgumentException e) {
            return Set.of();
        }
        Set<String> defined = new LinkedHashSet<>();
        if (!tokens.isEmpty() && tokens.get(0).isWord("with")) {
            try {
                for (Cte cte : parseCtes(tokens, new int[1])) {
                    defined.add(cte.name().toLowerCase(Locale.ROOT));
                }
            } catch (IllegalArgumentException e) {
                // 정의를 읽지 못하면 정의된 이름이 없는 것으로 본다 — 빠뜨리는 쪽보다 넘치게 세는 쪽이 낫다.
            }
        }
        Set<String> out = new LinkedHashSet<>();
        for (Token t : tokens) {
            if (isName(t)) {
                String name = identOf(t);
                if (wanted.test(name) && !defined.contains(name.toLowerCase(Locale.ROOT))) {
                    out.add(name);
                }
            }
        }
        return out;
    }

    /** 한 번의 {@link #split} 이 쌓는 상태 — 조각과, 조각이 빠진 자리의 대체 목록. */
    private static final class Splitting {
        final String sql;
        final List<Token> tokens;
        final Set<String> semanticTables;
        final Predicate<Set<String>> oneSource;
        final Set<String> cteNames = new LinkedHashSet<>();
        final List<Fragment> fragments = new ArrayList<>();
        final List<Replacement> replacements = new ArrayList<>();
        private Set<String> taken;
        private int generated;

        Splitting(String sql, List<Token> tokens, Set<String> semanticTables, Predicate<Set<String>> oneSource) {
            this.sql = sql;
            this.tokens = tokens;
            this.semanticTables = semanticTables;
            this.oneSource = oneSource;
        }

        /**
         * {@code [from,to)} 안의 괄호 서브쿼리에서 조각을 뗀다 — semantic table 을 읽는 가장 바깥 것부터. 두 source 를 읽는
         * 서브쿼리는 조각이 못 되므로 그 안으로 내려간다.
         */
        void claimSubqueries(int from, int to) {
            for (int i = 0; i < tokens.size(); i++) {
                Token open = tokens.get(i);
                if (open.start() < from || open.end() > to || !open.isSymbol('(') || i + 1 >= tokens.size()
                        || !(tokens.get(i + 1).isWord("select") || tokens.get(i + 1).isWord("with"))) {
                    continue;
                }
                int close = closing(tokens, i);
                int bodyStart = open.end();
                int bodyEnd = tokens.get(close).start();
                Set<String> read = tablesRead(tokens, bodyStart, bodyEnd, semanticTables);
                if (!read.isEmpty()) {
                    Set<String> ctesRead = tablesRead(tokens, bodyStart, bodyEnd, cteNames);
                    if (!ctesRead.isEmpty()) {
                        throw new IllegalArgumentException(subqueryReading(read) + " 이(가) CTE '"
                                + String.join("', '", ctesRead) + "' 도 함께 읽습니다."
                                + " table 을 읽는 서브쿼리는 CTE 를 읽을 수 없습니다.");
                    }
                    if (oneSource.test(read)) {
                        String name = freshName();
                        fragments.add(new Fragment(name, sql.substring(bodyStart, bodyEnd).trim(), read,
                                takesOneValue(i, close)));
                        replacements.add(new Replacement(open.start(), tokens.get(close).end(),
                                referenceTo(i, name)));
                    } else {
                        claimSubqueries(bodyStart, bodyEnd);
                        requireNoDirectRead(bodyStart, bodyEnd, subqueryReading(read));
                    }
                }
                i = close;
            }
        }

        // 절을 여는 FROM·JOIN 바로 뒤면 이름만 둬서 CTE 를 읽는 문장과 같은 모양이 되게 한다 — 그 밖의 자리(IN·스칼라 등)는 값을
        // 돌려주는 괄호여야 하므로 감싼다.
        private String referenceTo(int openIndex, String name) {
            Token prev = openIndex > 0 ? tokens.get(openIndex - 1) : null;
            return prev != null && (prev.isWord("join") || (prev.isWord("from") && opensFromClause(openIndex - 1)))
                    ? name : "(SELECT * FROM " + name + ")";
        }

        // 여러 행을 받는 자리가 아니면 값 하나를 쓰는 자리다: FROM·JOIN·LATERAL 뒤, FROM 목록의 쉼표 뒤, IN·EXISTS·ANY·ALL·SOME·
        // ARRAY 의 괄호, 집합 연산의 피연산자, 서브쿼리 안 CTE 의 본문. 모르는 자리를 값 하나로 보는 쪽이 안전하다 — 여러 행 자리를 값 하나로 잘못 보면
        // 드러나는 거절로 끝나지만, 거꾸로 보면 원본 DB 가 거부할 문장에 한 행을 골라 조용히 답한다.
        private boolean takesOneValue(int openIndex, int closeIndex) {
            Token prev = openIndex > 0 ? tokens.get(openIndex - 1) : null;
            if (prev == null || prev.isSymbol('(')) {
                Token next = closeIndex + 1 < tokens.size() ? tokens.get(closeIndex + 1) : null;
                if (prev == null || (next != null && isSetOperator(next)) || startsParenthesizedTable(openIndex)) {
                    return false;
                }
            }
            if (prev.kind() == Kind.WORD) {
                if (prev.isWord("from")) {
                    return !opensFromClause(openIndex - 1);
                }
                for (String w : MANY_ROWS_AFTER) {
                    if (prev.isWord(w)) {
                        return false;
                    }
                }
                if (prev.isWord("distinct") && openIndex > 1 && isSetOperator(tokens.get(openIndex - 2))) {
                    return false;
                }
            }
            return !(prev.isSymbol(',') && inFromList(tokens, openIndex - 1));
        }

        // 감싼 괄호를 거슬러 나가 그 괄호가 FROM·JOIN·LATERAL 뒤나 FROM 목록에서 열렸으면 괄호로 묶은 조인의 첫 표다.
        private boolean startsParenthesizedTable(int openIndex) {
            int outer = openIndex;
            while (outer > 0 && tokens.get(outer - 1).isSymbol('(')) {
                outer--;
            }
            if (outer == 0) {
                return false;
            }
            Token prev = tokens.get(outer - 1);
            return prev.isWord("join") || prev.isWord("lateral")
                    || (prev.isWord("from") && opensFromClause(outer - 1))
                    || (prev.isSymbol(',') && inFromList(tokens, outer - 1));
        }

        // IS DISTINCT FROM 과 EXTRACT(… FROM …) 의 FROM 뒤는 값 하나를 쓰는 자리다 — 절을 여는 FROM 은 같은 괄호 깊이의 앞에
        // SELECT 가 있다.
        private boolean opensFromClause(int fromIndex) {
            if (fromIndex > 0 && tokens.get(fromIndex - 1).isWord("distinct")) {
                return false;
            }
            int depth = 0;
            for (int j = fromIndex - 1; j >= 0; j--) {
                Token t = tokens.get(j);
                if (t.isSymbol(')')) {
                    depth++;
                } else if (t.isSymbol('(')) {
                    if (depth == 0) {
                        return false;
                    }
                    depth--;
                } else if (depth == 0 && t.isWord("select")) {
                    return true;
                }
            }
            return false;
        }

        private static boolean isSetOperator(Token t) {
            return t.isWord("union") || t.isWord("intersect") || t.isWord("except") || t.isWord("minus");
        }

        void requireNoDirectRead(int from, int to, String what) {
            Set<String> direct = directReads(from, to);
            if (!direct.isEmpty()) {
                throw new IllegalArgumentException(what + " 이(가) 서로 다른 source 의 table 을 읽으면서 "
                        + String.join(", ", direct) + " 을(를) 서브쿼리 없이 직접 읽습니다."
                        + " source 마다 CTE 나 서브쿼리로 나누세요.");
            }
        }

        // 서브쿼리에는 작성자가 붙인 이름이 없다(조각 이름 piece_N 은 시스템이 짓는다) — 작성자가 문장에서 찾아낼 수 있는 것은
        // 그 서브쿼리가 읽는 table 이다.
        private static String subqueryReading(Set<String> tables) {
            return "table " + String.join(", ", tables) + " 을(를) 읽는 서브쿼리";
        }

        /** 조각으로 빠지지 않고 {@code [from,to)} 에 남은 semantic table 읽기. */
        Set<String> directReads(int from, int to) {
            Set<String> out = new LinkedHashSet<>();
            for (int i = 0; i < tokens.size(); i++) {
                Token t = tokens.get(i);
                if (t.start() >= from && t.end() <= to && readsTable(tokens, i, semanticTables) && !replaced(t)) {
                    out.add(identOf(t));
                }
            }
            return out;
        }

        private boolean replaced(Token t) {
            for (Replacement r : replacements) {
                if (t.start() >= r.start() && t.end() <= r.end()) {
                    return true;
                }
            }
            return false;
        }

        /** 원문의 {@code [from,to)} 에 조각 자리의 대체를 적용한 글. */
        String apply(int from, int to) {
            List<Replacement> inside = replacements.stream()
                    .filter(r -> r.start() >= from && r.end() <= to)
                    .sorted(Comparator.comparingInt(Replacement::start))
                    .toList();
            StringBuilder sb = new StringBuilder();
            int at = from;
            for (Replacement r : inside) {
                sb.append(sql, at, r.start()).append(r.text());
                at = r.end();
            }
            return sb.append(sql, at, to).toString();
        }

        // 문장에 이미 나온 이름과 겹치지 않는다 — 겹치면 조합 문장에서 다른 것을 읽게 된다.
        private String freshName() {
            if (taken == null) {
                taken = new LinkedHashSet<>(semanticTables);
                for (Token t : tokens) {
                    if (isName(t)) {
                        taken.add(identOf(t).toLowerCase(Locale.ROOT));
                    }
                }
            }
            String name;
            do {
                name = "piece_" + (++generated);
            } while (!taken.add(name));
            return name;
        }
    }

    private static List<Cte> parseCtes(List<Token> tokens, int[] mainStart) {
        int i = 1;
        if (i < tokens.size() && tokens.get(i).isWord("recursive")) {
            throw new IllegalArgumentException("WITH RECURSIVE 는 나눌 수 없습니다.");
        }
        List<Cte> out = new ArrayList<>();
        while (true) {
            Token name = i < tokens.size() ? tokens.get(i) : null;
            if (name == null || (name.kind() != Kind.WORD && name.kind() != Kind.QUOTED)) {
                throw new IllegalArgumentException("CTE 이름을 읽을 수 없습니다.");
            }
            int start = name.start();
            i++;
            boolean columnList = false;
            if (i < tokens.size() && tokens.get(i).isSymbol('(')) {
                columnList = true;
                i = closing(tokens, i) + 1;
            }
            if (i >= tokens.size() || !tokens.get(i).isWord("as")) {
                throw new IllegalArgumentException("CTE '" + identOf(name) + "' 뒤에 AS 가 없습니다.");
            }
            i++;
            if (i < tokens.size() && tokens.get(i).isWord("not")) {
                i++;
            }
            if (i < tokens.size() && tokens.get(i).isWord("materialized")) {
                i++;
            }
            if (i >= tokens.size() || !tokens.get(i).isSymbol('(')) {
                throw new IllegalArgumentException("CTE '" + identOf(name) + "' 본문의 여는 괄호가 없습니다.");
            }
            int close = closing(tokens, i);
            out.add(new Cte(identOf(name), start, tokens.get(i).end(), tokens.get(close).start(),
                    tokens.get(close).end(), columnList));
            i = close + 1;
            if (i < tokens.size() && tokens.get(i).isSymbol(',')) {
                i++;
                continue;
            }
            break;
        }
        if (i >= tokens.size()) {
            throw new IllegalArgumentException("CTE 뒤에 본 문장이 없습니다.");
        }
        mainStart[0] = tokens.get(i).start();
        return out;
    }

    private static int closing(List<Token> tokens, int open) {
        int depth = 0;
        for (int i = open; i < tokens.size(); i++) {
            if (tokens.get(i).isSymbol('(')) {
                depth++;
            } else if (tokens.get(i).isSymbol(')') && --depth == 0) {
                return i;
            }
        }
        throw new IllegalArgumentException("괄호가 닫히지 않았습니다.");
    }

    private static Set<String> tablesRead(List<Token> tokens, int from, int to, Set<String> semanticTables) {
        Set<String> out = new LinkedHashSet<>();
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            if (t.start() >= from && t.end() <= to && readsTable(tokens, i, semanticTables)) {
                out.add(identOf(t));
            }
        }
        return out;
    }

    // 낱말 하나가 semantic table 을 읽는 것인가. CASE·GROUP·ORDER 는 SQL 예약어이면서 표준 객체 이름이 될 수 있다 — 따옴표 없이
    // 쓴 것은 table 자리에서만 table 이다. 아니면 CASE 식이 table 읽기로 잡혀 조각이 두 source 를 읽는 것으로 보인다.
    private static boolean readsTable(List<Token> tokens, int index, Set<String> semanticTables) {
        Token t = tokens.get(index);
        if (!isName(t) || !semanticTables.contains(identOf(t).toLowerCase(Locale.ROOT))) {
            return false;
        }
        if (t.kind() != Kind.WORD || !KEYWORD_NAMES.contains(t.ident())) {
            return true;
        }
        Token prev = index > 0 ? tokens.get(index - 1) : null;
        return prev != null && (prev.isWord("from") || prev.isWord("join") || prev.isSymbol('.')
                || (prev.isSymbol(',') && inFromList(tokens, index - 1)));
    }

    // 같은 괄호 깊이에서 쉼표 앞으로 거슬러 처음 만나는 절 머리가 FROM 인가 — 안쪽 괄호(EXTRACT(… FROM …) 등)는 건너뛰고,
    // 감싼 괄호에 닿으면 함수 인자·값 목록이다.
    private static boolean inFromList(List<Token> tokens, int commaIndex) {
        int depth = 0;
        for (int j = commaIndex - 1; j >= 0; j--) {
            Token t = tokens.get(j);
            if (t.isSymbol(')')) {
                depth++;
            } else if (t.isSymbol('(')) {
                if (depth == 0) {
                    return false;
                }
                depth--;
            } else if (depth == 0 && t.kind() == Kind.WORD) {
                if (t.isWord("from")) {
                    return true;
                }
                for (String w : CLAUSE_HEADS) {
                    if (t.isWord(w)) {
                        return false;
                    }
                }
            }
        }
        return false;
    }

    private static boolean readsAny(List<Token> tokens, int from, int to, Set<String> names) {
        for (Token t : tokens) {
            if (t.start() >= from && t.end() <= to && isName(t) && names.contains(identOf(t).toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isName(Token t) {
        return t.kind() == Kind.WORD || t.kind() == Kind.QUOTED;
    }

    private static String identOf(Token t) {
        return t.kind() == Kind.QUOTED ? t.text().substring(1, t.text().length() - 1) : t.text();
    }

    private static Set<String> lower(Set<String> names) {
        Set<String> out = new LinkedHashSet<>();
        if (names != null) {
            for (String n : names) {
                out.add(n.toLowerCase(Locale.ROOT));
            }
        }
        return out;
    }

    // ── 토큰 분할 ────────────────────────────────────────────────────────────

    // 문자열·주석·인용 경계는 그 방언의 토크나이저가 정한다 — 같은 규칙을 여기에 한 벌 더 두면 둘이 갈라진다.
    // 토크나이저의 토큰은 이 클래스의 Token 과 이름이 겹쳐 var 로 받는다.
    private static List<Token> tokenize(String s, Dialect dialect) {
        List<Token> out = new ArrayList<>();
        try {
            for (var t : dialect.tokenizer(s).tokenize()) {
                Kind kind = switch (t.type()) {
                    case EOF, HINT -> null;
                    case IDENTIFIER, KEYWORD -> Kind.WORD;
                    case QUOTED_IDENTIFIER -> Kind.QUOTED;
                    case STRING, NUMBER, PARAMETER -> Kind.LITERAL;
                    default -> Kind.SYMBOL;
                };
                if (kind != null) {
                    out.add(new Token(kind, kind == Kind.LITERAL ? "" : t.text(), t.start(), t.end()));
                }
            }
        } catch (ParseException e) {
            throw new IllegalArgumentException("문장을 읽을 수 없습니다: " + e.getMessage());
        }
        return out;
    }

    private static List<Token> tokenize(String s) {
        List<Token> out = new ArrayList<>();
        int n = s.length();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (c == '-' && i + 1 < n && s.charAt(i + 1) == '-') {
                while (i < n && s.charAt(i) != '\n') {
                    i++;
                }
            } else if (c == '/' && i + 1 < n && s.charAt(i + 1) == '*') {
                int end = s.indexOf("*/", i + 2);
                if (end < 0) {
                    throw new IllegalArgumentException("주석이 닫히지 않았습니다.");
                }
                i = end + 2;
            } else if (c == '$' && dollarTagEnd(s, i) > 0) {
                int tagEnd = dollarTagEnd(s, i);
                String tag = s.substring(i, tagEnd);
                int end = s.indexOf(tag, tagEnd);
                if (end < 0) {
                    throw new IllegalArgumentException("달러 인용 문자열이 닫히지 않았습니다.");
                }
                out.add(new Token(Kind.LITERAL, "", i, end + tag.length()));
                i = end + tag.length();
            } else if ((c == 'q' || c == 'Q') && i + 2 < n && s.charAt(i + 1) == '\'' && boundary(s, i)
                    && !Character.isWhitespace(s.charAt(i + 2))) {
                char open = s.charAt(i + 2);
                char close = switch (open) {
                    case '[' -> ']';
                    case '(' -> ')';
                    case '{' -> '}';
                    case '<' -> '>';
                    default -> open;
                };
                int end = s.indexOf(String.valueOf(close) + "'", i + 3);
                if (end < 0) {
                    throw new IllegalArgumentException("문자열이 닫히지 않았습니다.");
                }
                out.add(new Token(Kind.LITERAL, "", i, end + 2));
                i = end + 2;
            } else if (c == '\'') {
                boolean escapes = i > 0 && (s.charAt(i - 1) == 'e' || s.charAt(i - 1) == 'E') && boundary(s, i - 1);
                int end = quoteEnd(s, i, '\'', escapes);
                out.add(new Token(Kind.LITERAL, "", i, end));
                i = end;
            } else if (c == '"' || c == '`') {
                int end = quoteEnd(s, i, c, false);
                out.add(new Token(Kind.QUOTED, s.substring(i, end), i, end));
                i = end;
            } else if (Character.isDigit(c)) {
                int end = i;
                while (end < n && (Character.isLetterOrDigit(s.charAt(end)) || s.charAt(end) == '.'
                        || s.charAt(end) == '_')) {
                    end++;
                }
                out.add(new Token(Kind.LITERAL, "", i, end));
                i = end;
            } else if (Character.isLetter(c) || c == '_') {
                int end = i;
                while (end < n && (Character.isLetterOrDigit(s.charAt(end)) || s.charAt(end) == '_'
                        || s.charAt(end) == '$' || s.charAt(end) == '#')) {
                    end++;
                }
                out.add(new Token(Kind.WORD, s.substring(i, end), i, end));
                i = end;
            } else {
                out.add(new Token(Kind.SYMBOL, String.valueOf(c), i, i + 1));
                i++;
            }
        }
        return out;
    }

    // 직전 글자가 식별자의 일부가 아닌 자리 — {@code seq'x'} 의 끝 {@code q} 를 q-인용으로 읽지 않기 위한 경계.
    private static boolean boundary(String s, int i) {
        return i == 0 || !(Character.isLetterOrDigit(s.charAt(i - 1)) || s.charAt(i - 1) == '_');
    }

    private static int dollarTagEnd(String s, int i) {
        int j = i + 1;
        while (j < s.length() && (Character.isLetterOrDigit(s.charAt(j)) || s.charAt(j) == '_')) {
            j++;
        }
        return j < s.length() && s.charAt(j) == '$' && (j == i + 1 || !Character.isDigit(s.charAt(i + 1)))
                ? j + 1 : -1;
    }

    private static int quoteEnd(String s, int open, char quote, boolean backslashEscapes) {
        int i = open + 1;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (backslashEscapes && c == '\\') {
                i += 2;
            } else if (c == quote) {
                if (i + 1 < s.length() && s.charAt(i + 1) == quote) {
                    i += 2;
                } else {
                    return i + 1;
                }
            } else {
                i++;
            }
        }
        throw new IllegalArgumentException("따옴표가 닫히지 않았습니다.");
    }
}
