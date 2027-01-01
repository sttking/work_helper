package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Add;
import com.daquv.quvi.sqlast.exp.Alias;
import com.daquv.quvi.sqlast.exp.All;
import com.daquv.quvi.sqlast.exp.And;
import com.daquv.quvi.sqlast.exp.Anonymous;
import com.daquv.quvi.sqlast.exp.Any;
import com.daquv.quvi.sqlast.exp.BareTableHint;
import com.daquv.quvi.sqlast.exp.Between;
import com.daquv.quvi.sqlast.exp.BooleanLiteral;
import com.daquv.quvi.sqlast.exp.Bracket;
import com.daquv.quvi.sqlast.exp.CTE;
import com.daquv.quvi.sqlast.exp.Case;
import com.daquv.quvi.sqlast.exp.Cast;
import com.daquv.quvi.sqlast.exp.Collate;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Compute;
import com.daquv.quvi.sqlast.exp.Connect;
import com.daquv.quvi.sqlast.exp.ConnectByRoot;
import com.daquv.quvi.sqlast.exp.Array;
import com.daquv.quvi.sqlast.exp.AtTimeZone;
import com.daquv.quvi.sqlast.exp.CharacterSet;
import com.daquv.quvi.sqlast.exp.Hint;
import com.daquv.quvi.sqlast.exp.IgnoreNulls;
import com.daquv.quvi.sqlast.exp.IndexTableHint;
import com.daquv.quvi.sqlast.exp.JSONExtract;
import com.daquv.quvi.sqlast.exp.JSONExtractScalar;
import com.daquv.quvi.sqlast.exp.Keep;
import com.daquv.quvi.sqlast.exp.Lock;
import com.daquv.quvi.sqlast.exp.Multiset;
import com.daquv.quvi.sqlast.exp.National;
import com.daquv.quvi.sqlast.exp.NullSafeEQ;
import com.daquv.quvi.sqlast.exp.NullSafeNEQ;
import com.daquv.quvi.sqlast.exp.Overlaps;
import com.daquv.quvi.sqlast.exp.Parameter;
import com.daquv.quvi.sqlast.exp.ParenTableHint;
import com.daquv.quvi.sqlast.exp.RegexpILike;
import com.daquv.quvi.sqlast.exp.RegexpLike;
import com.daquv.quvi.sqlast.exp.Slice;
import com.daquv.quvi.sqlast.exp.TableSample;
import com.daquv.quvi.sqlast.exp.Top;
import com.daquv.quvi.sqlast.exp.WithTableHint;
import com.daquv.quvi.sqlast.exp.Cube;
import com.daquv.quvi.sqlast.exp.CurrentDate;
import com.daquv.quvi.sqlast.exp.CurrentTime;
import com.daquv.quvi.sqlast.exp.CurrentTimestamp;
import com.daquv.quvi.sqlast.exp.CurrentUser;
import com.daquv.quvi.sqlast.exp.DPipe;
import com.daquv.quvi.sqlast.exp.DataType;
import com.daquv.quvi.sqlast.exp.DataTypeParam;
import com.daquv.quvi.sqlast.exp.Distinct;
import com.daquv.quvi.sqlast.exp.Div;
import com.daquv.quvi.sqlast.exp.EQ;
import com.daquv.quvi.sqlast.exp.Except;
import com.daquv.quvi.sqlast.exp.Exists;
import com.daquv.quvi.sqlast.exp.Extract;
import com.daquv.quvi.sqlast.exp.Fetch;
import com.daquv.quvi.sqlast.exp.Filter;
import com.daquv.quvi.sqlast.exp.From;
import com.daquv.quvi.sqlast.exp.Func;
import com.daquv.quvi.sqlast.exp.GT;
import com.daquv.quvi.sqlast.exp.GTE;
import com.daquv.quvi.sqlast.exp.Group;
import com.daquv.quvi.sqlast.exp.GroupingSets;
import com.daquv.quvi.sqlast.exp.Having;
import com.daquv.quvi.sqlast.exp.ILike;
import com.daquv.quvi.sqlast.exp.Includes;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.If;
import com.daquv.quvi.sqlast.exp.In;
import com.daquv.quvi.sqlast.exp.Intersect;
import com.daquv.quvi.sqlast.exp.IntDiv;
import com.daquv.quvi.sqlast.exp.Interval;
import com.daquv.quvi.sqlast.exp.Is;
import com.daquv.quvi.sqlast.exp.Join;
import com.daquv.quvi.sqlast.exp.LT;
import com.daquv.quvi.sqlast.exp.LTE;
import com.daquv.quvi.sqlast.exp.Lambda;
import com.daquv.quvi.sqlast.exp.Kwarg;
import com.daquv.quvi.sqlast.exp.Dot;
import com.daquv.quvi.sqlast.exp.Lateral;
import com.daquv.quvi.sqlast.exp.Like;
import com.daquv.quvi.sqlast.exp.Limit;
import com.daquv.quvi.sqlast.exp.Literal;
import com.daquv.quvi.sqlast.exp.Mod;
import com.daquv.quvi.sqlast.exp.Mul;
import com.daquv.quvi.sqlast.exp.NEQ;
import com.daquv.quvi.sqlast.exp.Neg;
import com.daquv.quvi.sqlast.exp.Not;
import com.daquv.quvi.sqlast.exp.Null;
import com.daquv.quvi.sqlast.exp.Offset;
import com.daquv.quvi.sqlast.exp.Or;
import com.daquv.quvi.sqlast.exp.Order;
import com.daquv.quvi.sqlast.exp.Ordered;
import com.daquv.quvi.sqlast.exp.Paren;
import com.daquv.quvi.sqlast.exp.Pivot;
import com.daquv.quvi.sqlast.exp.PivotAlias;
import com.daquv.quvi.sqlast.exp.Placeholder;
import com.daquv.quvi.sqlast.exp.Prior;
import com.daquv.quvi.sqlast.exp.Qualify;
import com.daquv.quvi.sqlast.exp.RespectNulls;
import com.daquv.quvi.sqlast.exp.Rollup;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Star;
import com.daquv.quvi.sqlast.exp.Struct;
import com.daquv.quvi.sqlast.exp.PropertyEQ;
import com.daquv.quvi.sqlast.exp.Sub;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Substring;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.TableAlias;
import com.daquv.quvi.sqlast.exp.TryCast;
import com.daquv.quvi.sqlast.exp.Tuple;
import com.daquv.quvi.sqlast.exp.Union;
import com.daquv.quvi.sqlast.exp.Values;
import com.daquv.quvi.sqlast.exp.Var;
import com.daquv.quvi.sqlast.exp.Where;
import com.daquv.quvi.sqlast.exp.Window;
import com.daquv.quvi.sqlast.exp.WindowSpec;
import com.daquv.quvi.sqlast.exp.With;
import com.daquv.quvi.sqlast.exp.WithinGroup;
import com.daquv.quvi.sqlast.exp.Xor;
import com.daquv.quvi.sqlast.exp.Alter;
import com.daquv.quvi.sqlast.exp.ColumnDef;
import com.daquv.quvi.sqlast.exp.Command;
import com.daquv.quvi.sqlast.exp.Constraint;
import com.daquv.quvi.sqlast.exp.Create;
import com.daquv.quvi.sqlast.exp.Delete;
import com.daquv.quvi.sqlast.exp.Drop;
import com.daquv.quvi.sqlast.exp.Grant;
import com.daquv.quvi.sqlast.exp.Insert;
import com.daquv.quvi.sqlast.exp.Merge;
import com.daquv.quvi.sqlast.exp.OnConflict;
import com.daquv.quvi.sqlast.exp.Revoke;
import com.daquv.quvi.sqlast.exp.TruncateTable;
import com.daquv.quvi.sqlast.exp.Update;
import com.daquv.quvi.sqlast.exp.When;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * 토큰 → AST. 문장은 재귀 하강, 식은 우선순위 사다리로 내려간다.
 *
 * <p><b>모르는 문법은 {@link ParseException} 으로 멈춘다.</b> 근사로 읽어 넘기지 않는다 — 이
 * 이식의 출발점이 "조용히 다르게 읽히는 것" 이었다.
 *
 * <p>스레드 안전하지 않다. 한 번 쓰고 버린다.
 */
public class Parser {

    /**
     * 괄호 없이 쓰는 내장 상수 — 이름은 컬럼처럼 생겼지만 컬럼이 아니다.
     *
     * <p>컬럼으로 읽으면 <b>참조 추출에 없는 컬럼이 올라가</b> 카탈로그 검증이 막히고, 절 분해도
     * 상수식을 "행마다 달라지는 값" 으로 오판한다.
     */
    private static final Map<String, Supplier<Expression>> NILADIC_CONSTANTS = Map.of(
            "CURRENT_DATE", CurrentDate::new,
            "CURRENT_TIMESTAMP", CurrentTimestamp::new,
            "CURRENT_TIME", CurrentTime::new,
            "CURRENT_USER", CurrentUser::new,
            // Oracle 표기. 상류도 같은 node 로 접는다.
            "SYSDATE", CurrentTimestamp::new);

    /** {@code DATE '…'} 처럼 타입 이름이 문자열 앞에 붙는 형태. 뒤에 문자열이 와야 성립한다. */
    private static final Set<String> TYPED_LITERAL_PREFIXES = Set.of(
            "DATE", "TIME", "TIMESTAMP", "TIMESTAMPTZ", "DATETIME", "JSON", "JSONB", "UUID");

    /** {@code INTERVAL} 의 단위. 화이트리스트로 두는 이유는 뒤따르는 식별자를 무턱대고
     *  단위로 먹으면 {@code INTERVAL '1' + x} 같은 것이 조용히 망가지기 때문이다. */
    private static final Set<String> INTERVAL_UNITS = Set.of(
            "YEAR", "QUARTER", "MONTH", "WEEK", "DAY", "HOUR", "MINUTE", "SECOND",
            "MILLISECOND", "MICROSECOND");

    /** 단위가 앞이 아닌 자리에 오는 방언({@link Dialect#dateUnitArguments()})에서 그 자리가 단위로 읽히는 낱말. 이 밖의 이름은
     *  컬럼으로 남겨 판정을 받는다 — 단위 자리라는 이유로 아무 이름이나 판정에서 빼면 숨긴 열이 거기로 샌다. */
    private static final Set<String> DATE_UNIT_WORDS = Set.of(
            "YEAR", "QUARTER", "MONTH", "WEEK", "DAY", "HOUR", "MINUTE", "SECOND",
            "MILLISECOND", "MICROSECOND", "DAYOFWEEK", "DAYOFYEAR", "ISOWEEK", "ISOYEAR",
            "DATE", "TIME", "DATETIME");

    private static final Set<String> WEEKDAYS = Set.of(
            "SUNDAY", "MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY");

    /** 값의 첫 낱말이 되는 예약어 — 나머지 예약어가 뒤따르면 앞의 낱말은 별칭이다. */
    private static final Set<String> OPERAND_KEYWORDS = Set.of(
            "CASE", "CAST", "EXISTS", "FALSE", "INTERVAL", "LEFT", "NOT", "NULL", "RIGHT", "TRUE");

    /** 첫 인자가 날짜 단위 이름인 함수들 — tsql 계열. 그 자리는 컬럼이 아니다. */
    private static final Set<String> DATEPART_HEADED = Set.of(
            "DATEADD", "DATEDIFF", "DATENAME", "DATEPART", "DATE_TRUNC", "DATETRUNC");

    /** {@code CURRENT} 뒤에 붙어 상수가 되는 Db2 special register — 시각 넷은 따로 접는다. */
    private static final Set<String> SPECIAL_REGISTERS = Set.of(
            "SCHEMA", "SERVER", "TIMEZONE", "PATH", "SQLID", "DEGREE", "ISOLATION",
            "CLIENT_ACCTNG", "CLIENT_APPLNAME", "CLIENT_USERID", "CLIENT_WRKSTNNAME",
            "MEMBER", "TEMPORAL_SYSTEM_TIME", "TEMPORAL_BUSINESS_TIME");

    /** 같은 타입의 다른 철자. 상류가 정규 이름으로 접으므로 대조하려면 같이 접는다. */
    private static final Map<String, String> TYPE_ALIASES = Map.of(
            "STRING", "TEXT",
            "INTEGER", "INT",
            "BOOL", "BOOLEAN",
            "REAL", "FLOAT",
            "NUMERIC", "DECIMAL",
            "DEC", "DECIMAL");

    private final Dialect dialect;
    private final List<Token> tokens;
    private int pos;

    // 재귀 하강이라 중첩 한 겹이 스택 프레임 십수 개다. 한도가 없으면 수백 겹의 괄호가
    // StackOverflowError 가 되어 RuntimeException 만 받는 호출자의 "읽을 수 없음" 경로를 비껴간다.
    private static final int MAX_NESTING = 100;
    private int nesting;

    // 이항 연산(AND·OR·||·+ …)은 루프로 읽어 위 한도를 쓰지 않지만, 트리는 항 수만큼 왼쪽으로 깊어지고
    // 그 트리를 재귀로 도는 쪽(Generator·walk·copy·equals)이 수백 겹에서 StackOverflowError 를 낸다.
    // 그래서 다 읽은 문장의 깊이를 따로 잰다. 중첩 한도 안의 문장도 200겹 가까이 닿으므로 그보다 크게,
    // postgres 생성이 1MB 스레드 스택에서 넘어지는 500겹 남짓보다는 넉넉히 작게 둔다.
    private static final int MAX_DEPTH = 300;

    /**
     * 힌트가 붙을 자리는 {@code SELECT} 바로 뒤 하나뿐이다. 그런데 토큰열에 남겨 두면 그 밖의
     * 자리에 놓인 힌트가 <b>파싱 실패</b>가 된다 — 지금은 조용히 버려지고 있으므로 그건 회귀다.
     * 그래서 스트림에서 떼어 내고 자리만 기억한다: 아는 자리는 읽고, 모르는 자리는 예전처럼 버린다.
     */
    private final Map<Integer, String> hints = new HashMap<>();

    public Parser(Dialect dialect, List<Token> tokens) {
        this.dialect = dialect;
        List<Token> plain = new ArrayList<>(tokens.size());
        for (Token token : tokens) {
            if (token.type() == TokenType.HINT) {
                hints.put(plain.size(), token.text());
            } else {
                plain.add(token);
            }
        }
        this.tokens = plain;
    }

    /**
     * 문장 목록. <b>문장 사이에는 세미콜론이 있어야 한다</b> — 없이 이어지면 파싱 실패다.
     *
     * <p>이 검사가 없으면 문장이 아닌 것이 문장 여러 개로 읽힌다: {@code DROP TABLE users} 는
     * 이름 셋이라 "식 세 개" 로 통과해 버린다. 읽기 전용 게이트가 문장 <b>개수</b>로도 판정하는
     * 이상, 아무 토막이나 개수를 만들어 내면 안 된다.
     */
    public List<Expression> parse() {
        List<Expression> statements = new ArrayList<>();
        while (!at(TokenType.EOF)) {
            if (match(TokenType.SEMICOLON)) {
                continue;
            }
            statements.add(withinDepth(statement()));
            if (!at(TokenType.EOF) && !at(TokenType.SEMICOLON)) {
                throw haltedAfterStatement();
            }
        }
        return statements;
    }

    /**
     * 문장을 다 읽었는데 토큰이 남은 두 경우를 <b>가려서</b> 알린다.
     *
     * <p>뭉뚱그리면 이식되지 않은 구문이 "문장이 끝나지 않았다" 로 나간다. 그 말은 <b>원문이
     * 잘못됐다</b>는 뜻이라 고객은 제 SQL 을 고치려 들고, 우리에게는 이식 요청 신호가 남지 않는다.
     * 남은 토큰이 새 문장을 시작할 모양인가가 두 경우를 가른다.
     *
     * <p>예: {@code IS DISTINCT FROM} 의 {@code FROM} 이 절 경계로 보여 이 자리에서 멎는다.
     */
    private ParseException haltedAfterStatement() {
        Token token = peek();
        if (looksLikeQuery()) {
            return new ParseException("문장 사이에 세미콜론이 없다 - '" + token.text() + "'",
                    token.line(), token.col());
        }
        // 원인까지 단정하지 않는다 — 여기서는 문법 오류와 미이식 구문을 가릴 수 없다. 다만
        // "문장이 끝났다" 가 아니라는 것만은 확실하고, 그 오해가 이번 인시던트였다.
        return new ParseException(
                "'" + token.text() + "' 부터 읽지 못했다 - 문법이 틀렸거나 아직 이식되지 않은 구문이다",
                token.line(), token.col());
    }

    public Expression parseOne() {
        List<Expression> statements = parse();
        if (statements.size() != 1) {
            throw new ParseException("문장이 " + statements.size() + "개다 - parseOne 은 하나만 받는다");
        }
        return statements.get(0);
    }

    private static Expression withinDepth(Expression statement) {
        Deque<Expression> nodes = new ArrayDeque<>();
        Deque<Integer> depths = new ArrayDeque<>();
        nodes.push(statement);
        depths.push(1);
        while (!nodes.isEmpty()) {
            Expression node = nodes.pop();
            int depth = depths.pop();
            if (depth > MAX_DEPTH) {
                throw new ParseException("식이 " + MAX_DEPTH + "겹보다 깊다 - AND·OR·연산자를 너무 길게 이어 썼다");
            }
            for (Expression child : node.children()) {
                nodes.push(child);
                depths.push(depth + 1);
            }
        }
        return statement;
    }

    private Expression nested(Supplier<Expression> parse) {
        if (++nesting > MAX_NESTING) {
            nesting--;
            throw new ParseException("중첩이 " + MAX_NESTING + "겹을 넘는다", peek().line(), peek().col());
        }
        try {
            return parse.get();
        } finally {
            nesting--;
        }
    }

    // ── 문장 ──────────────────────────────────────────────────────────

    private Expression statement() {
        int mark = pos;
        return spanned(mark, nested(this::statementInner));
    }

    private Expression statementInner() {
        // 상류 parse_one 은 질의가 아닌 <b>식 하나</b>도 받는다. 코퍼스의 상당수가 그 형태라
        // 여기서 갈라 주지 않으면 diff 가 문법 문제가 아니라 진입점 문제로 전부 실패한다.
        if (!startsQueryStatement()) {
            return expression();
        }
        With with = at(TokenType.KEYWORD, "WITH") ? withClause() : null;
        Expression query = setOperation();
        if (with != null) {
            query.set("with", with);
        }
        return query;
    }

    /**
     * {@code SELECT * EXCEPT (a, b) REPLACE (x AS a)} — 별에 붙는 수식.
     *
     * <p>{@code EXCEPT} 는 집합 연산과 철자가 같다. 가르는 것은 <b>괄호 안</b>이다: 컬럼 목록이면
     * 수식이고 질의면 집합 연산이다.
     */
    private Expression starModifiers(Star star) {
        if (peek().isKeyword("EXCEPT") && peek(1).type() == TokenType.L_PAREN && !isQueryKeywordAfterParens(1)) {
            advance();
            star.set("except", parenthesizedList());
        }
        // EXCLUDE 는 snowflake·duckdb 의 EXCEPT 다. 못 읽으면 뺀 컬럼이 결과에 남는다.
        if (isWord(peek(), "EXCLUDE") && peek(1).type() == TokenType.L_PAREN) {
            // snowflake 는 EXCEPT 를 안 받는다 — 철자를 접으면 재생성본이 그 DB 에서 안 돈다.
            star.set("exceptKeyword", peek().text());
            advance();
            star.set("except", parenthesizedList());
        }
        if (isWord(peek(), "RENAME") && peek(1).type() == TokenType.L_PAREN) {
            advance();
            expect(TokenType.L_PAREN, "RENAME 여는 괄호");
            List<Expression> renames = new ArrayList<>();
            do {
                renames.add(aliased(expression()));
            } while (match(TokenType.COMMA));
            expect(TokenType.R_PAREN, "RENAME 닫는 괄호");
            star.set("rename", renames);
        }
        // REPLACE 는 어느 방언에서도 예약어가 아니다 — 철자로 알아본다.
        if (isWord(peek(), "REPLACE") && peek(1).type() == TokenType.L_PAREN) {
            advance();
            expect(TokenType.L_PAREN, "REPLACE 여는 괄호");
            List<Expression> replacements = new ArrayList<>();
            do {
                replacements.add(aliased(expression()));
            } while (match(TokenType.COMMA));
            expect(TokenType.R_PAREN, "REPLACE 닫는 괄호");
            star.set("replace", replacements);
        }
        return star;
    }

    /** 예약어로 등록됐든 아니든 그 철자인가. */
    private static boolean isWord(Token token, String word) {
        return (token.type() == TokenType.KEYWORD || token.type() == TokenType.IDENTIFIER)
                && token.text().equalsIgnoreCase(word);
    }

    /** 여기서부터 질의가 시작하는가. 괄호 안까지 들여다본다. */
    private boolean looksLikeQuery() {
        return isQueryKeywordAfterParens(0);
    }

    // 질의를 여는 키워드는 여기 한 곳에만 둔다 — 새 시작어를 더할 때 고칠 자리가 하나다.
    private boolean isQueryKeywordAfterParens(int ahead) {
        int at = ahead;
        while (peek(at).type() == TokenType.L_PAREN) {
            at++;
        }
        Token first = peek(at);
        return first.isKeyword("SELECT") || first.isKeyword("WITH") || first.isKeyword("VALUES");
    }

    /**
     * <b>문장 자리</b>에서 질의가 시작하는가.
     *
     * <p>괄호 안이 질의라고 해서 문장 전체가 질의인 것은 아니다: {@code (SELECT …) > 3} 은
     * 비교식이고 {@code (SELECT …) UNION …} 은 질의다. 닫는 괄호 뒤에 무엇이 오는가가 가른다.
     * 소스 자리({@code FROM (SELECT …) AS d})에는 이 판정을 쓰지 않는다 — 거기서는 뒤에
     * 별칭이 오는 것이 정상이다.
     */
    private boolean startsQueryStatement() {
        if (!looksLikeQuery()) {
            return false;
        }
        if (!at(TokenType.L_PAREN)) {
            return true;
        }
        return afterMatchingParen().map(Parser::continuesQuery).orElse(true);
    }

    private static boolean continuesQuery(Token token) {
        // 닫는 괄호가 뒤따르면 <b>우리가 이미 괄호 안</b>이라는 뜻이다(서브쿼리·FROM 소스).
        // 그 자리에서 괄호 묶음은 질의 전체이지 비교식의 좌변이 아니다.
        return token.type() == TokenType.EOF || token.type() == TokenType.SEMICOLON
                || token.type() == TokenType.R_PAREN
                || token.isKeyword("UNION") || token.isKeyword("INTERSECT") || token.isKeyword("EXCEPT")
                || token.isKeyword("ORDER") || token.isKeyword("LIMIT") || token.isKeyword("OFFSET");
    }

    /** 여는 괄호와 짝이 맞는 닫는 괄호 <b>바로 뒤</b>의 토큰. 짝이 안 맞으면 empty. */
    private Optional<Token> afterMatchingParen() {
        int depth = 0;
        for (int index = pos; index < tokens.size(); index++) {
            TokenType type = tokens.get(index).type();
            if (type == TokenType.L_PAREN) {
                depth++;
            } else if (type == TokenType.R_PAREN) {
                depth--;
                if (depth == 0) {
                    return Optional.of(tokens.get(Math.min(index + 1, tokens.size() - 1)));
                }
            } else if (type == TokenType.EOF) {
                break;
            }
        }
        return Optional.empty();
    }

    private With withClause() {
        int withMark = pos;
        expectKeyword("WITH");
        With with = new With();
        if (matchKeyword("RECURSIVE")) {
            with.set("recursive", true);
        }
        List<Expression> ctes = new ArrayList<>();
        do {
            int cteMark = pos;
            CTE cte = new CTE();
            Identifier name = identifier();
            List<Expression> columns = at(TokenType.L_PAREN) ? parenthesizedIdentifiers() : null;
            expectKeyword("AS");
            expect(TokenType.L_PAREN, "CTE 본문 여는 괄호");
            cte.set("this", statement());
            expect(TokenType.R_PAREN, "CTE 본문 닫는 괄호");
            TableAlias alias = new TableAlias();
            alias.set("this", name);
            alias.set("columns", columns);
            spanAt(alias, name.start(), tokens.get(pos - 1).end());
            cte.set("alias", alias);
            ctes.add(spanned(cteMark, cte));
        } while (match(TokenType.COMMA));
        with.set("expressions", ctes);
        return spanned(withMark, with);
    }

    /**
     * UNION / INTERSECT / EXCEPT — 좌결합.
     *
     * <p>ORDER BY·LIMIT·OFFSET 은 <b>집합 연산 전체</b>에 붙지 마지막 피연산자에 붙지 않는다.
     * 그래서 {@link #selectCore()} 가 아니라 여기서 읽는다 — 안쪽에서 읽으면
     * {@code A UNION B ORDER BY x} 의 정렬이 B 한쪽만 정렬하는 트리가 된다.
     */
    private Expression setOperation() {
        int mark = pos;
        Expression left = selectCore();
        while (true) {
            Expression combined;
            if (matchKeyword("UNION")) {
                combined = new Union();
            } else if (matchKeyword("INTERSECT")) {
                combined = new Intersect();
            } else if (peek().isKeyword("EXCEPT") || peek().isKeyword("MINUS")) {
                // Oracle 의 MINUS 는 EXCEPT 다. 못 읽으면 두 질의 중 뒤엣것이 통째로 사라진다.
                combined = new Except();
                if (peek().isKeyword("MINUS")) {
                    combined.set("op", peek().text());
                }
                advance();
            } else {
                return trailingClauses(left);
            }
            // ALL 이 없으면 DISTINCT 다. 상류가 이 불리언을 항상 채우므로 우리도 채운다.
            boolean all = matchKeyword("ALL");
            if (!all) {
                matchKeyword("DISTINCT");
            }
            // duckdb `UNION BY NAME` — 위치가 아니라 <b>컬럼 이름</b>으로 맞춘다. 버리면
            // 순서가 다른 두 질의가 조용히 엉뚱하게 붙는다.
            if (peek().isKeyword("BY") && isWord(peek(1), "NAME")) {
                advance();
                advance();
                combined.set("byName", true);
            }
            combined.set("this", left);
            combined.set("expression", selectCore());
            combined.set("distinct", !all);
            left = spanned(mark, combined);
        }
    }

    private Expression selectCore() {
        int mark = pos;
        return spanned(mark, selectCoreInner());
    }

    private Expression selectCoreInner() {
        if (at(TokenType.L_PAREN)) {
            // 괄호 친 질의 — (SELECT ...) UNION (SELECT ...)
            int save = pos;
            advance();
            if (looksLikeQuery()) {
                Subquery wrapped = new Subquery();
                wrapped.set("this", statement());
                expect(TokenType.R_PAREN, "질의 닫는 괄호");
                return wrapped;
            }
            pos = save;
        }
        if (peek().isKeyword("VALUES")) {
            return valuesQuery();
        }
        expectKeyword("SELECT");
        Select select = new Select();
        String hintText = hints.get(pos);
        if (hintText != null) {
            select.set("hint", hint(hintText));
        }
        // SQL_CALC_FOUND_ROWS · STRAIGHT_JOIN — 질의의 동작을 바꾸는 수식어다. 안 읽으면
        // 컬럼 이름으로 먹히고 첫 projection 이 그 별칭이 된다.
        List<Expression> modifiers = new ArrayList<>();
        while (peek().isKeyword("SQL_CALC_FOUND_ROWS") || peek().isKeyword("STRAIGHT_JOIN")) {
            Var modifier = new Var();
            modifier.set("this", peek().text());
            modifiers.add(spanned(pos, modifier));
            advance();
        }
        if (!modifiers.isEmpty()) {
            select.set("modifiers", modifiers);
        }
        if (peek().isKeyword("DISTINCT")) {
            int distinctMark = pos;
            advance();
            Distinct distinct = new Distinct();
            // DISTINCT ON (…) — postgres. 안 읽으면 `ON(…)` 이 projection 함수 호출로,
            // 뒤따르는 `*` 가 별칭 자리로 밀려 FROM 의 테이블 이름이 통째로 사라진다.
            if (peek().isKeyword("ON") && peek(1).type() == TokenType.L_PAREN) {
                advance();
                distinct.set("on", parenthesizedList());
            }
            select.set("distinct", spanned(distinctMark, distinct));
        } else if (peek().isKeyword("ALL") && !isNameContext(1)) {
            advance();
        }
        if (peek().isKeyword("TOP")) {
            select.set("top", top());
        }
        select.set("expressions", projections());

        if (peek().isKeyword("FROM")) {
            int fromMark = pos;
            advance();
            From from = new From();
            from.set("this", tableSource());
            spanned(fromMark, from);
            select.set("from", from);
            List<Expression> joins = joins();
            if (!joins.isEmpty()) {
                select.set("joins", joins);
            }
        }
        // ClickHouse PREWHERE — WHERE 앞에 온다. 뜻은 WHERE 와 같되 읽는 컬럼을 줄이는
        // 최적화라 버리면 계획이 달라지고, 안 읽으면 그 자리에서 문장이 끝난 것으로 보인다.
        if (dialect.preWhereClause() && peek().isKeyword("PREWHERE")) {
            int preMark = pos;
            advance();
            Where preWhere = new Where();
            preWhere.set("this", expression());
            select.set("prewhere", spanned(preMark, preWhere));
        }
        if (peek().isKeyword("WHERE")) {
            int whereMark = pos;
            advance();
            Where where = new Where();
            where.set("this", expression());
            select.set("where", spanned(whereMark, where));
        }
        // SOQL `WITH SECURITY_ENFORCED` — WHERE 와 GROUP BY 사이. 버리면 field 권한 검사 없이 도는 질의가 된다.
        if (peek().isKeyword("WITH") && !dialect.selectWithFilters().isEmpty()
                && dialect.selectWithFilters().contains(peek(1).text().toUpperCase(Locale.ROOT))) {
            advance();
            Token filter = peek();
            advance();
            Var filterWord = word(filter.text());
            spanAt(filterWord, filter.start(), filter.end());
            select.set("withFilter", filterWord);
        }
        // Oracle 계층 질의 — WHERE 와 GROUP BY 사이가 제 자리다.
        if (peek().isKeyword("START") || peek().isKeyword("CONNECT")) {
            select.set("connect", hierarchical());
        }
        if (peek().isKeyword("GROUP")) {
            int groupMark = pos;
            advance();
            expectKeyword("BY");
            select.set("group", spanned(groupMark, groupBy()));
        }
        if (peek().isKeyword("HAVING")) {
            int havingMark = pos;
            advance();
            Having having = new Having();
            having.set("this", expression());
            select.set("having", spanned(havingMark, having));
        }
        if (peek().isKeyword("QUALIFY")) {
            int qualifyMark = pos;
            advance();
            Qualify qualify = new Qualify();
            qualify.set("this", expression());
            select.set("qualify", spanned(qualifyMark, qualify));
        }
        return select;
    }

    /**
     * {@code TOP 10 [PERCENT] [WITH TIES] [START AT m]} — tsql·Sybase·SAP IQ 의 행 제한. {@code LIMIT}
     * 과 뜻은 같아도 자리가 달라({@code SELECT} 바로 뒤) 같은 node 에 담으면 재생성이 문법을 잃는다.
     *
     * <p>{@code TOP (10)} 은 괄호 친 개수다. 식으로 읽으면 {@code TOP} 이라는 <b>함수 호출</b>이
     * 되고 뒤따르는 projection 이 그 별칭으로 밀려, 에러 없이 행 제한만 사라진다.
     */
    private Top top() {
        int mark = pos;
        expectKeyword("TOP");
        Top node = new Top();
        // 개수는 값 하나다. 식으로 읽으면 `TOP 10 * FROM t` 의 `*` 가 곱셈이 되어 FROM 의 테이블 이름이 사라진다.
        node.set("this", primary());
        if (matchKeyword("PERCENT")) {
            node.set("percent", true);
        }
        if (peek().isKeyword("WITH") && peek(1).isKeyword("TIES")) {
            advance();
            advance();
            node.set("withTies", true);
        }
        // SAP IQ — 시작 행(1부터). START 를 예약하지 않은 방언에서는 오지 않는다. 안 읽으면
        // START 가 projection 으로, AT 이 그 별칭으로 읽혀 에러 없이 페이지 위치가 사라진다.
        if (peek().isKeyword("START") && peek(1).text().equalsIgnoreCase("AT")) {
            advance();
            advance();
            node.set("start", primary());
        }
        return spanned(mark, node);
    }

    /**
     * {@code /*+ INDEX(t i) REBALANCE *}{@code /} 안쪽. 항목은 이름 하나이거나 이름에 인자가
     * 붙은 것이고, 인자는 <b>쉼표 없이 공백으로</b> 이어진다 — 식이 아니라 이름의 나열이다.
     *
     * <p>통째로 문자열 하나로 들면 어느 힌트가 어느 대상에 걸렸는지가 트리에서 사라진다.
     */
    private Hint hint(String text) {
        List<Token> inner;
        try {
            inner = dialect.tokenizer(text.substring(3, text.length() - 2).strip()).tokenize();
        } catch (ParseException e) {
            // `/*+` 로 시작한 설명 주석처럼 안쪽이 SQL 토큰으로 안 읽히는 힌트 — 문장 전체를 실패시키지 않고
            // 원문 그대로 들고 간다. 대괄호를 식별자 인용으로 쓰는 방언에서 `[[인용]]` 이 든 글이 여기 걸린다.
            Hint raw = new Hint();
            raw.set("raw", text);
            return raw;
        }
        List<Expression> items = new ArrayList<>();
        int at = 0;
        while (at < inner.size() && inner.get(at).type() != TokenType.EOF) {
            Token name = inner.get(at++);
            if (name.type() == TokenType.COMMA) {
                continue;
            }
            if (at < inner.size() && inner.get(at).type() == TokenType.L_PAREN) {
                at++;
                List<Expression> arguments = new ArrayList<>();
                while (at < inner.size() && inner.get(at).type() != TokenType.R_PAREN
                        && inner.get(at).type() != TokenType.EOF) {
                    Token argument = inner.get(at++);
                    if (argument.type() == TokenType.COMMA) {
                        continue;
                    }
                    Var value = new Var();
                    value.set("this", argument.text());
                    arguments.add(value);
                }
                at++;
                Anonymous call = new Anonymous();
                call.set("this", name.text());
                call.set("expressions", arguments);
                items.add(call);
            } else {
                Var value = new Var();
                value.set("this", name.text());
                items.add(value);
            }
        }
        Hint node = new Hint();
        node.set("expressions", items);
        return node;
    }

    /** {@code VALUES (1, 'a'), (2, 'b')} — 행을 직접 적은 질의. */
    private Values valuesQuery() {
        int mark = pos;
        expectKeyword("VALUES");
        Values values = new Values();
        List<Expression> rows = new ArrayList<>();
        do {
            int rowMark = pos;
            Tuple row = new Tuple();
            // Db2 는 `VALUES 1` · `VALUES CURRENT DATE` 처럼 괄호 없는 한 칸짜리 행을 받는다.
            // 트리는 괄호 친 것과 같다 — 재생성은 괄호를 붙이고 Db2 는 그것도 받는다.
            List<Expression> cells = at(TokenType.L_PAREN) ? parenthesizedList() : List.of(expression());
            row.set("expressions", cells);
            rows.add(spanned(rowMark, row));
        } while (match(TokenType.COMMA));
        values.set("expressions", rows);
        return spanned(mark, values);
    }

    /**
     * {@code START WITH … CONNECT BY [NOCYCLE] PRIOR …} — Oracle 계층 질의.
     *
     * <p>두 절은 순서를 바꿔 쓸 수 있어 한 자리에서 함께 읽는다.
     */
    private Connect hierarchical() {
        int mark = pos;
        Connect connect = new Connect();
        for (int guard = 0; guard < 2; guard++) {
            if (peek().isKeyword("START") && peek(1).isKeyword("WITH")) {
                advance();
                advance();
                connect.set("start", expression());
            } else if (peek().isKeyword("CONNECT") && peek(1).isKeyword("BY")) {
                advance();
                advance();
                if (matchKeyword("NOCYCLE")) {
                    connect.set("nocycle", true);
                }
                connect.set("this", expression());
            } else {
                break;
            }
        }
        return spanned(mark, connect);
    }

    /**
     * {@code ROLLUP(…)}·{@code CUBE(…)} 는 평범한 그룹 키가 아니라 <b>제 키</b>에 담긴다 —
     * 그룹 키 목록에 섞어 두면 "어느 축으로 소계를 내는가" 가 트리에서 사라진다.
     */
    private Group groupBy() {
        Group group = new Group();
        // GROUP BY ALL — 키를 적지 않고 "집계가 아닌 projection 전부" 를 뜻한다. 컬럼 이름으로
        // 읽으면 실재하지 않는 `ALL` 로 묶는 질의가 된다.
        if (peek().isKeyword("ALL") && !isNameContext(1)) {
            advance();
            group.set("all", true);
            return group;
        }
        List<Expression> keys = new ArrayList<>();
        List<Expression> rollup = new ArrayList<>();
        List<Expression> cube = new ArrayList<>();
        List<Expression> sets = new ArrayList<>();
        do {
            int keyMark = pos;
            if (peek().isKeyword("ROLLUP") && peek(1).type() == TokenType.L_PAREN) {
                advance();
                Rollup node = new Rollup();
                node.set("expressions", parenthesizedList());
                rollup.add(spanned(keyMark, node));
            } else if (peek().isKeyword("GROUPING") && peek(1).isKeyword("SETS")) {
                advance();
                advance();
                GroupingSets node = new GroupingSets();
                node.set("expressions", groupingSetItems());
                sets.add(spanned(keyMark, node));
            } else if (peek().isKeyword("CUBE") && peek(1).type() == TokenType.L_PAREN) {
                advance();
                Cube node = new Cube();
                node.set("expressions", parenthesizedList());
                cube.add(spanned(keyMark, node));
            } else {
                keys.add(expression());
            }
        } while (match(TokenType.COMMA));
        // MySQL 은 소계 축을 뒤에 붙인다 — `GROUP BY a WITH ROLLUP`. 안 읽으면 그 절부터
        // 문법 오류로 보이고, 버리면 소계 행이 사라진다.
        if (peek().isKeyword("WITH") && isWord(peek(1), "ROLLUP")) {
            advance();
            int rollupMark = pos;
            advance();
            rollup.add(spanned(rollupMark, new Rollup()));
        }
        // ClickHouse `GROUP BY a WITH TOTALS` — 합계 행이 하나 더 나온다. 버리면 행 수가 달라진다.
        if (dialect.groupByTotals() && peek().isKeyword("WITH") && peek(1).isKeyword("TOTALS")) {
            advance();
            advance();
            group.set("totals", true);
        }
        if (!keys.isEmpty()) {
            group.set("expressions", keys);
        }
        if (!rollup.isEmpty()) {
            group.set("rollup", rollup);
        }
        if (!cube.isEmpty()) {
            group.set("cube", cube);
        }
        if (!sets.isEmpty()) {
            group.set("grouping_sets", sets);
        }
        return group;
    }

    /**
     * {@code GROUPING SETS ((a, b), (), c)} — 항목 하나하나가 <b>그 자체로 하나의 그룹 키
     * 묶음</b>이다. 빈 괄호는 "전체 합계" 라 버리면 안 된다.
     */
    private List<Expression> groupingSetItems() {
        expect(TokenType.L_PAREN, "GROUPING SETS 여는 괄호");
        List<Expression> items = new ArrayList<>();
        do {
            int itemMark = pos;
            if (at(TokenType.L_PAREN)) {
                advance();
                Tuple tuple = new Tuple();
                if (!at(TokenType.R_PAREN)) {
                    tuple.set("expressions", expressionList());
                }
                expect(TokenType.R_PAREN, "GROUPING SETS 항목 닫는 괄호");
                items.add(spanned(itemMark, tuple));
            } else {
                items.add(expression());
            }
        } while (match(TokenType.COMMA));
        expect(TokenType.R_PAREN, "GROUPING SETS 닫는 괄호");
        return items;
    }

    private List<Expression> parenthesizedIdentifiers() {
        expect(TokenType.L_PAREN, "컬럼 목록 여는 괄호");
        List<Expression> columns = new ArrayList<>();
        do {
            columns.add(identifier());
        } while (match(TokenType.COMMA));
        expect(TokenType.R_PAREN, "컬럼 목록 닫는 괄호");
        return columns;
    }

    private List<Expression> parenthesizedList() {
        expect(TokenType.L_PAREN, "여는 괄호");
        List<Expression> items = expressionList();
        expect(TokenType.R_PAREN, "닫는 괄호");
        return items;
    }

    /** ORDER BY / LIMIT / OFFSET — set operation 뒤에도 붙으므로 따로 뗀다. */
    private Expression trailingClauses(Expression query) {
        if (peek().isKeyword("ORDER")) {
            int orderMark = pos;
            advance();
            // ORDER SIBLINGS BY — 계층 안 형제끼리만 정렬한다. 평범한 ORDER BY 로 접으면
            // 재생성이 계층을 무너뜨린 순서를 낸다.
            boolean siblings = matchKeyword("SIBLINGS");
            expectKeyword("BY");
            Order order = orderItems();
            if (siblings) {
                order.set("siblings", true);
            }
            query.set("order", spanned(orderMark, order));
        }
        if (peek().isKeyword("LIMIT")) {
            int limitMark = pos;
            advance();
            Limit limit = new Limit();
            Expression first = expression();
            // MySQL `LIMIT 10, 20` — 앞이 건너뛸 수, 뒤가 가져올 수다. 순서가 OFFSET/LIMIT 과
            // 반대라 앞엣것을 개수로 읽으면 조용히 다른 구간을 가져온다.
            if (match(TokenType.COMMA)) {
                Offset skipped = new Offset();
                skipped.set("expression", first);
                query.set("offset", spanned(limitMark, skipped));
                limit.set("expression", expression());
            } else {
                limit.set("expression", first);
            }
            // ClickHouse `LIMIT n BY expr` — 질의 전체가 아니라 <b>그룹마다</b> n 행이다.
            // 버리면 행 수가 통째로 달라지고, 안 읽으면 그 자리에서 문장이 끝난 것으로 보인다.
            if (dialect.limitByClause() && peek().isKeyword("BY")) {
                advance();
                List<Expression> by = new ArrayList<>();
                do {
                    by.add(expression());
                } while (match(TokenType.COMMA));
                limit.set("by", by);
            }
            query.set("limit", spanned(limitMark, limit));
        }
        if (peek().isKeyword("OFFSET")) {
            int offsetMark = pos;
            advance();
            Offset offset = new Offset();
            offset.set("expression", expression());
            // OFFSET n ROW[S] — 개수 뒤의 단위어는 문법 장식이라 트리에 남기지 않는다.
            if (!matchKeyword("ROWS")) {
                matchKeyword("ROW");
            }
            query.set("offset", spanned(offsetMark, offset));
        }
        if (peek().isKeyword("FETCH")) {
            query.set("fetch", fetch());
        }
        // ClickHouse 꼬리 지시 — 실행 파라미터와 출력 형식이다. 버리면 재생성본이 다른 설정으로 돈다.
        if (dialect.queryTailDirectives()) {
            if (peek().isKeyword("SETTINGS")) {
                advance();
                List<Expression> settings = new ArrayList<>();
                do {
                    int settingMark = pos;
                    EQ setting = new EQ();
                    setting.set("this", identifier());
                    expect(TokenType.EQ, "SETTINGS 의 등호");
                    setting.set("expression", expression());
                    settings.add(spanned(settingMark, setting));
                } while (match(TokenType.COMMA));
                query.set("settings", settings);
            }
            if (peek().isKeyword("FORMAT")) {
                advance();
                Var format = new Var();
                format.set("this", identifier().name());
                query.set("format", format);
            }
        }
        // Spark 의 배치·정렬 절. 버리면 결과 순서와 파티션 배치가 달라진다.
        for (String clause : List.of("DISTRIBUTE", "CLUSTER", "SORT")) {
            if (peek().isKeyword(clause) && isWord(peek(1), "BY")) {
                int mark = pos;
                advance();
                advance();
                Order items = orderItems();
                items.set("kind", clause);
                query.set(clause.toLowerCase(Locale.ROOT), spanned(mark, items));
            }
        }
        // Sybase ASE 소계 행 — ORDER BY 뒤, 잠금 절 앞이 제 자리고 여럿 올 수 있다. 버리면
        // 소계 행이 사라진다.
        List<Expression> computes = new ArrayList<>();
        while (peek().isKeyword("COMPUTE")) {
            int computeMark = pos;
            advance();
            Compute compute = new Compute();
            compute.set("expressions", expressionList());
            if (matchKeyword("BY")) {
                compute.set("by", expressionList());
            }
            computes.add(spanned(computeMark, compute));
        }
        if (!computes.isEmpty()) {
            query.set("compute", computes);
        }
        // 문장 꼬리의 잠금·격리·계획 절. Db2 는 이 절들의 순서가 자유라 한 번에 하나씩, 더 없을 때까지
        // 읽는다. 재생성은 정해진 순서로 낸다 — Sybase 는 그 순서만 받고 Db2 는 어느 순서든 받는다.
        while (readQueryTailClause(query)) {
            // 다음 절
        }
        return query;
    }

    /** @return 절 하나를 읽었으면 {@code true} — 호출자가 다음 절을 다시 묻는다. */
    private boolean readQueryTailClause(Expression query) {
        // FOR UPDATE — 질의가 잠금을 건다. 버리면 재생성본이 잠그지 않고 돈다. FOR READ ONLY ·
        // FOR FETCH ONLY 는 그 반대 선언이라 같은 자리에 든다.
        if (query.list("locks").isEmpty() && peek().isKeyword("FOR")
                && (isWord(peek(1), "UPDATE") || isWord(peek(1), "SHARE")
                || ((peek(1).isKeyword("READ") || peek(1).isKeyword("FETCH")) && peek(2).isKeyword("ONLY")))) {
            query.set("locks", List.of(lock()));
            return true;
        }
        // Sybase ASE — 이 문장만의 격리 수준. 버리면 재생성본이 session 기본 격리로 돈다.
        if (query.string("isolation") == null && peek().isKeyword("AT") && peek(1).isKeyword("ISOLATION")) {
            advance();
            advance();
            query.set("isolation", isolationLevel());
            return true;
        }
        // Db2 — 같은 뜻을 `WITH UR|CS|RS|RR` 로 쓴다. 문장이 끝난 뒤의 WITH 는 다른 어느 방언에서도
        // 문법이 아니라 방언을 가리지 않는다.
        if (query.string("isolation") == null && peek().isKeyword("WITH") && isIsolationLevelWord(peek(1))
                && endsQueryTail(peek(2))) {
            advance();
            query.set("isolation", peek().text());
            query.set("isolationWith", true);
            advance();
            return true;
        }
        // Db2 — 옵티마이저에 주는 행 수 힌트. 버리면 다른 계획으로 돈다.
        if (query.node("optimizeFor") == null && peek().isKeyword("OPTIMIZE") && peek(1).isKeyword("FOR")) {
            advance();
            advance();
            Token count = peek();
            if (count.type() != TokenType.NUMBER) {
                throw halted("OPTIMIZE FOR 뒤에 행 수가 없다");
            }
            advance();
            query.set("optimizeFor", spanned(pos - 1, Literal.number(count.text())));
            if (!matchKeyword("ROWS")) {
                expectKeyword("ROW");
            }
            return true;
        }
        if (!query.flag("browse") && peek().isKeyword("FOR") && peek(1).isKeyword("BROWSE")) {
            advance();
            advance();
            query.set("browse", true);
            return true;
        }
        // Sybase ASE 추상 계획 — 옵티마이저 힌트와 같은 성격이라 버리면 다른 계획으로 돈다.
        if (query.node("plan") == null && peek().isKeyword("PLAN")) {
            advance();
            Token plan = peek();
            if (plan.type() != TokenType.STRING) {
                throw halted("PLAN 뒤에 계획 문자열이 없다");
            }
            advance();
            Literal text = Literal.text(unquote(plan.text()));
            spanAt(text, plan.start(), plan.end());
            query.set("plan", text);
            return true;
        }
        return false;
    }

    private static boolean isIsolationLevelWord(Token token) {
        return isWord(token, "UR") || isWord(token, "CS") || isWord(token, "RS") || isWord(token, "RR");
    }

    /** 격리 절 뒤에 올 수 있는 것 — 문장 끝이거나 다른 꼬리 절이다. 그 밖이면 CTE 이름과 헷갈린다. */
    private static boolean endsQueryTail(Token token) {
        return token.type() == TokenType.EOF || token.type() == TokenType.SEMICOLON
                || token.type() == TokenType.R_PAREN
                || token.isKeyword("FOR") || token.isKeyword("OPTIMIZE");
    }

    /** {@code READ UNCOMMITTED} · {@code READ COMMITTED} · {@code REPEATABLE READ} · {@code SERIALIZABLE} · {@code 0}~{@code 3}. */
    private String isolationLevel() {
        Token first = peek();
        if (first.type() == TokenType.NUMBER || isWord(first, "SERIALIZABLE")) {
            advance();
            return first.text();
        }
        if ((isWord(first, "READ") && (isWord(peek(1), "UNCOMMITTED") || isWord(peek(1), "COMMITTED")))
                || (isWord(first, "REPEATABLE") && isWord(peek(1), "READ"))) {
            advance();
            Token second = peek();
            advance();
            return first.text() + " " + second.text();
        }
        throw halted("AT ISOLATION 뒤에 격리 수준이 없다");
    }

    private Lock lock() {
        int mark = pos;
        expectKeyword("FOR");
        Lock lock = new Lock();
        if (peek().isKeyword("READ") || peek().isKeyword("FETCH")) {
            String word = peek().text();
            advance();
            expectKeyword("ONLY");
            lock.set("this", word + " ONLY");
            return spanned(mark, lock);
        }
        lock.set("this", peek().text());
        advance();
        // FOR UPDATE OF a, b — 잠글 대상을 좁힌다. 안 읽으면 OF 에서 문장이 멎는다.
        if (isWord(peek(), "OF")) {
            advance();
            lock.set("expressions", expressionList());
        }
        if (isWord(peek(), "NOWAIT")) {
            advance();
            lock.set("wait", false);
        } else if (isWord(peek(), "SKIP") && isWord(peek(1), "LOCKED")) {
            advance();
            advance();
            lock.set("skipLocked", true);
        }
        return spanned(mark, lock);
    }

    /**
     * {@code FETCH FIRST 10 ROWS ONLY} · {@code FETCH NEXT 10 PERCENT ROWS WITH TIES}.
     *
     * <p>{@code PERCENT}·{@code WITH TIES} 를 버리면 재생성이 행 수를 바꾼다 — 그래서 장식이
     * 아니라 값으로 든다. {@code FIRST}/{@code NEXT}·{@code ROW}/{@code ROWS} 는 뜻이 같아
     * 원문 철자만 지키고 트리에서는 가르지 않는다.
     */
    private Fetch fetch() {
        int mark = pos;
        expectKeyword("FETCH");
        Fetch node = new Fetch();
        if (peek().isKeyword("FIRST") || peek().isKeyword("NEXT")) {
            node.set("direction", peek().text());
            advance();
        }
        if (!peek().isKeyword("ROW") && !peek().isKeyword("ROWS")) {
            node.set("count", expression());
        }
        if (matchKeyword("PERCENT")) {
            node.set("percent", true);
        }
        if (!matchKeyword("ROWS")) {
            matchKeyword("ROW");
        }
        if (matchKeyword("ONLY")) {
            node.set("only", true);
        } else if (peek().isKeyword("WITH") && peek(1).isKeyword("TIES")) {
            advance();
            advance();
            node.set("withTies", true);
        }
        return spanned(mark, node);
    }

    /** {@code ORDER BY} 뒤의 항목 목록. 윈도우 안에서도 같은 문법이라 한 곳에 둔다. */
    private Order orderItems() {
        Order order = new Order();
        if (peek().isKeyword("ALL") && !isNameContext(1) && !peek(1).isKeyword("DESC")
                && !peek(1).isKeyword("ASC")) {
            advance();
            order.set("all", true);
            return order;
        }
        List<Expression> items = new ArrayList<>();
        do {
            int itemMark = pos;
            Ordered ordered = new Ordered();
            ordered.set("this", expression());
            orderDirection(ordered);
            items.add(spanned(itemMark, ordered));
        } while (match(TokenType.COMMA));
        order.set("expressions", items);
        return order;
    }

    /** 방향어가 <b>없으면 키도 없다</b> — 그 경우 방언 기본값이고, 채워 넣으면 원문에 없던 값이 생긴다. */
    private void orderDirection(Ordered ordered) {
        if (matchKeyword("DESC")) {
            ordered.set("desc", true);
        } else if (matchKeyword("ASC")) {
            ordered.set("desc", false);
        }
        if (matchKeyword("NULLS")) {
            // 원문이 말했을 때만 기록한다. 방언 기본값을 채워 넣으면 원문에 없던 절이 생긴다.
            if (matchKeyword("FIRST")) {
                ordered.set("nulls_first", true);
            } else if (matchKeyword("LAST")) {
                ordered.set("nulls_first", false);
            } else {
                Token token = peek();
                throw new ParseException("NULLS 뒤에 FIRST/LAST 가 없다", token.line(), token.col());
            }
        }
    }

    private List<Expression> projections() {
        List<Expression> items = new ArrayList<>();
        do {
            items.add(assignmentAlias(aliased(expression())));
        } while (match(TokenType.COMMA));
        return items;
    }

    /**
     * {@code SELECT nm = emp_name} — T-SQL 계열의 별칭 지정. 비교로 읽힌 것을 되돌린다. 좌변이
     * 한정자 없는 이름 하나일 때만이다 — {@code t.a = b} 는 별칭이 될 수 없다.
     */
    private Expression assignmentAlias(Expression item) {
        if (!dialect.assignmentAliasInProjection() || !(item instanceof EQ eq) || eq.string("op") != null) {
            return item;
        }
        if (!(eq.left() instanceof Column column) || column.arg("table") != null || column.identifier() == null) {
            return item;
        }
        Alias alias = new Alias();
        alias.set("this", eq.right());
        alias.set("alias", column.identifier());
        if (eq.hasSpan()) {
            spanAt(alias, eq.start(), eq.end());
        }
        return alias;
    }

    private Expression aliased(Expression value) {
        int mark = pos;
        Expression aliased = aliasedInner(value);
        // 별칭 node 는 <b>이미 읽은 좌변부터</b> 덮는다. 여기서 mark 를 쓰면 `AS q` 만 잡힌다.
        if (aliased != value && value.hasSpan() && pos > mark) {
            spanAt(aliased, value.start(), tokens.get(pos - 1).end());
        }
        return aliased;
    }

    private Expression aliasedInner(Expression value) {
        boolean explicit = matchKeyword("AS");
        // `stack(…) AS (a, b)` — 이름 없이 컬럼 목록만 온다. 이름을 요구하면 여기서 멈춘다.
        if (explicit && at(TokenType.L_PAREN)) {
            Alias alias = new Alias();
            alias.set("this", value);
            alias.set("columns", parenthesizedIdentifiers());
            return alias;
        }
        if (explicit || at(TokenType.IDENTIFIER) || at(TokenType.QUOTED_IDENTIFIER)) {
            if (!explicit && !canStartAlias()) {
                return value;
            }
            Alias alias = new Alias();
            alias.set("this", value);
            alias.set("alias", aliasIdentifier());
            return alias;
        }
        return value;
    }

    private boolean canStartAlias() {
        if (at(TokenType.IDENTIFIER) && aliasStops.contains(peek().text().toUpperCase(Locale.ROOT))) {
            return false;
        }
        return at(TokenType.IDENTIFIER) || at(TokenType.QUOTED_IDENTIFIER) || at(TokenType.STRING);
    }

    /**
     * 별칭 자리에서는 따옴표 문자열도 <b>인용 식별자</b>다. {@code "} 를 문자열로 읽는 방언
     * (MySQL 기본값)에서도 {@code AS "col"} 은 이름이지 값이 아니다 — 토크나이저는 그 자리를
     * 모르므로 여기서 갈라 준다.
     */
    private Identifier aliasIdentifier() {
        if (at(TokenType.STRING)) {
            Token token = peek();
            advance();
            return Identifier.of(unquote(token.text()), true);
        }
        return identifier();
    }

    // ── FROM / JOIN ───────────────────────────────────────────────────

    private Expression tableSource() {
        int mark = pos;
        return spanned(mark, nested(this::tableSourceInner));
    }

    private Expression tableSourceInner() {
        Expression source;
        if (peek().isKeyword("LATERAL")) {
            int lateralMark = pos;
            advance();
            Lateral lateral = new Lateral();
            lateral.set("this", tableSource());
            source = spanned(lateralMark, lateral);
        } else if (at(TokenType.L_PAREN)) {
            source = parenthesizedSource();
        } else if (peek().isKeyword("ONLY") && !isNameContext(1)) {
            // postgres `FROM ONLY t` — 상속 자식 테이블을 따라가지 말라는 뜻이다. 안 읽으면
            // ONLY 가 테이블 이름이 되고 진짜 이름이 그 별칭으로 밀린다.
            advance();
            source = table();
            source.set("only", true);
        } else {
            source = table();
        }
        // UNNEST(x) WITH ORDINALITY — 행 번호 컬럼이 하나 더 생긴다. 버리면 별칭 컬럼 목록의
        // 개수가 안 맞는다.
        if (peek().isKeyword("WITH") && peek(1).isKeyword("ORDINALITY")) {
            advance();
            advance();
            source.set("ordinality", true);
        } else {
            withOffset(source);
        }
        // 힌트는 별칭 앞에도 뒤에도 온다 — tsql 은 `t WITH (NOLOCK) a`, mysql 은 `t a USE INDEX (i)`.
        // Sybase 는 테이블(또는 별칭) 뒤의 괄호가 인덱스 힌트라 그 자리를 별칭의 컬럼 목록으로
        // 읽으면 안 된다 — 파생 테이블의 괄호는 여전히 컬럼 목록이다.
        // ClickHouse `FROM t FINAL` — 병합 완료본을 읽으라는 지시다. 예약하지 않으면 별칭으로
        // 먹히고 중복 행이 섞인 결과가 에러 없이 나온다.
        finalModifier(source);
        boolean parenIsIndexHint = source instanceof Table && dialect.parenAfterTableIsIndexHint();
        List<Expression> hints = new ArrayList<>(tableHints(parenIsIndexHint));
        Expression sample = tableSample();
        TableAlias alias = tableAlias(source instanceof Table);
        if (alias != null) {
            source.set("alias", alias);
        }
        // `FROM t AS x FINAL` — 별칭 뒤에도 온다.
        finalModifier(source);
        hints.addAll(tableHints(parenIsIndexHint));
        if (sample == null) {
            sample = tableSample();
        }
        // bigquery 는 별칭 뒤다 — `UNNEST(x) AS v WITH OFFSET AS i`.
        withOffset(source);
        if (!hints.isEmpty()) {
            source.set("hints", hints);
        }
        if (sample != null) {
            source.set("sample", sample);
        }
        List<Expression> pivots = pivots();
        if (!pivots.isEmpty()) {
            source.set("pivots", pivots);
        }
        return source;
    }

    // bigquery `WITH OFFSET [AS] 이름` — WITH ORDINALITY 와 같은 것. 행 번호 컬럼이 하나 더 생긴다.
    private void withOffset(Expression source) {
        if (peek().isKeyword("WITH") && isWord(peek(1), "OFFSET")) {
            advance();
            advance();
            source.set("offset", true);
            if (matchKeyword("AS") || at(TokenType.IDENTIFIER)) {
                source.set("offsetAlias", identifier());
            }
        }
    }

    private void finalModifier(Expression source) {
        if (dialect.finalTableModifier() && peek().isKeyword("FINAL")) {
            advance();
            source.set("final", true);
        }
    }

    /**
     * {@code WITH (NOLOCK)} · {@code USE INDEX (i)} — 잠금·인덱스 지시. 버리면 재생성본이
     * 다른 격리 수준이나 다른 계획으로 돈다. 에러는 나지 않는다.
     */
    private List<Expression> tableHints(boolean parenIsIndexHint) {
        List<Expression> hints = new ArrayList<>();
        while (true) {
            int mark = pos;
            if (peek().isKeyword("WITH") && peek(1).type() == TokenType.L_PAREN) {
                advance();
                WithTableHint hint = new WithTableHint();
                hint.set("expressions", varList());
                hints.add(spanned(mark, hint));
            } else if (atTableHintsWithoutWith()) {
                WithTableHint hint = new WithTableHint();
                hint.set("expressions", varList());
                hints.add(spanned(mark, hint));
            } else if ((peek().isKeyword("USE") || peek().isKeyword("FORCE") || peek().isKeyword("IGNORE"))
                    && isWord(peek(1), "INDEX")) {
                IndexTableHint hint = new IndexTableHint();
                hint.set("this", peek().text());
                advance();
                advance();
                hint.set("expressions", parenthesizedIdentifiers());
                hints.add(spanned(mark, hint));
            } else if (peek().isKeyword("HOLDLOCK") || peek().isKeyword("NOHOLDLOCK")
                    || peek().isKeyword("READPAST") || peek().isKeyword("SHARED")) {
                // Sybase ASE — 낱말 하나가 잠금 지시다. 예약어가 아닌 방언에서는 별칭으로 읽힌다.
                BareTableHint hint = new BareTableHint();
                hint.set("this", peek().text());
                advance();
                hints.add(spanned(mark, hint));
            } else if (peek().isKeyword("PARALLEL")) {
                BareTableHint hint = new BareTableHint();
                hint.set("this", peek().text());
                advance();
                if (at(TokenType.NUMBER)) {
                    Token degree = peek();
                    advance();
                    hint.set("expression", spanned(pos - 1, Literal.number(degree.text())));
                }
                hints.add(spanned(mark, hint));
            } else if (parenIsIndexHint && at(TokenType.L_PAREN)) {
                hints.add(parenTableHint());
            } else {
                return hints;
            }
        }
    }

    /**
     * {@code (UPDLOCK)} — {@code WITH} 없이 적은 테이블 힌트가 여기서 시작하는가. 함수 인자·컬럼 목록으로 읽으면
     * 잠금 지시가 에러 없이 사라진다. 첫 낱말이 힌트일 때만이다 — {@code fn(o.id, snapshot)} 의 뒤 인자는 컬럼이다.
     * {@code INDEX(ix)} 로 시작하면 뒤에 다른 힌트가 섞였는지까지 본다.
     */
    private boolean atTableHintsWithoutWith() {
        if (dialect.tableHintsWithoutWith().isEmpty() || !at(TokenType.L_PAREN)) {
            return false;
        }
        if (!isWord(peek(1), "INDEX")) {
            return isTableHintWord(1);
        }
        int depth = 1;
        for (int ahead = 2; depth > 0 && peek(ahead).type() != TokenType.EOF; ahead++) {
            if (peek(ahead).type() == TokenType.L_PAREN) {
                depth++;
            } else if (peek(ahead).type() == TokenType.R_PAREN) {
                depth--;
            } else if (depth == 1 && isTableHintWord(ahead)) {
                return true;
            }
        }
        return false;
    }

    private boolean isTableHintWord(int ahead) {
        Token token = peek(ahead);
        return (token.type() == TokenType.KEYWORD || token.type() == TokenType.IDENTIFIER)
                && dialect.tableHintsWithoutWith().contains(token.text().toUpperCase(Locale.ROOT))
                && peek(ahead + 1).type() != TokenType.DOT;
    }

    /**
     * {@code (INDEX idx PREFETCH 16 LRU)} · 옛 문법 {@code (idx)} — Sybase ASE 인덱스 힌트. 다른
     * 방언에서 이 괄호는 테이블 함수 호출이라 {@code Dialect.parenAfterTableIsIndexHint()} 가 가른다.
     */
    private ParenTableHint parenTableHint() {
        int mark = pos;
        expect(TokenType.L_PAREN, "인덱스 힌트 여는 괄호");
        ParenTableHint hint = new ParenTableHint();
        if (isWord(peek(), "INDEX") && peek(1).type() != TokenType.R_PAREN) {
            advance();
            hint.set("keyword", true);
        }
        hint.set("this", identifier());
        while (!at(TokenType.R_PAREN)) {
            if (isWord(peek(), "PREFETCH")) {
                advance();
                Token size = peek();
                if (size.type() != TokenType.NUMBER) {
                    throw halted("PREFETCH 뒤에 크기가 없다");
                }
                advance();
                hint.set("prefetch", spanned(pos - 1, Literal.number(size.text())));
            } else if (isWord(peek(), "LRU") || isWord(peek(), "MRU")) {
                hint.set("cache", peek().text());
                advance();
            } else {
                throw halted("인덱스 힌트를 읽지 못했다");
            }
        }
        expect(TokenType.R_PAREN, "인덱스 힌트 닫는 괄호");
        return spanned(mark, hint);
    }

    /**
     * 표본 추출. 안 읽으면 표본이 전수가 된다. 방언마다 모양이 갈려 조각을 다 선택적으로 둔다 —
     * {@code TABLESAMPLE SYSTEM (10)} · {@code TABLESAMPLE SYSTEM (10 PERCENT)} ·
     * {@code TABLESAMPLE (10 PERCENT)} · {@code TABLESAMPLE 10 PERCENT} · {@code SAMPLE (10)}.
     * 읽은 모양을 그대로 들어야 재생성이 그 방언에서 돈다.
     */
    private Expression tableSample() {
        if (!peek().isKeyword("TABLESAMPLE") && !peek().isKeyword("SAMPLE")) {
            return null;
        }
        int mark = pos;
        TableSample sample = new TableSample();
        sample.set("keyword", peek().text());
        advance();
        // 방식 이름은 있을 때만. 뒤에 괄호나 숫자가 바로 오면 이름이 생략된 것이다.
        if ((at(TokenType.IDENTIFIER) || at(TokenType.KEYWORD)) && !at(TokenType.L_PAREN)) {
            Var method = new Var();
            method.set("this", identifier().name());
            sample.set("method", method);
        }
        boolean parenthesized = match(TokenType.L_PAREN);
        if (parenthesized) {
            sample.set("paren", true);
        }
        sample.set("percent", expression());
        if (isWord(peek(), "PERCENT") || isWord(peek(), "ROWS")) {
            Var unit = new Var();
            unit.set("this", peek().text());
            sample.set("unit", unit);
            advance();
        }
        if (parenthesized) {
            expect(TokenType.R_PAREN, "표본 닫는 괄호");
        }
        return spanned(mark, sample);
    }

    private List<Expression> varList() {
        expect(TokenType.L_PAREN, "여는 괄호");
        List<Expression> items = new ArrayList<>();
        do {
            int mark = pos;
            Var item = new Var();
            item.set("this", peek().text());
            advance();
            items.add(spanned(mark, item));
        } while (match(TokenType.COMMA));
        expect(TokenType.R_PAREN, "닫는 괄호");
        return items;
    }

    /**
     * 괄호로 시작하는 소스. 괄호 안이 질의인지 조인 묶음인지는 <b>끝까지 읽어 봐야</b> 갈린다 —
     * {@code ((SELECT 1) AS a(b))} 는 안이 질의처럼 보이지만 별칭이 괄호 안에 있어 질의로
     * 읽으면 닫는 괄호가 안 맞는다. 그래서 질의로 먼저 시도하고, 안 맞으면 되감는다.
     */
    private Expression parenthesizedSource() {
        int save = pos;
        if (looksLikeQuery()) {
            advance();
            Subquery subquery = new Subquery();
            subquery.set("this", statement());
            if (at(TokenType.R_PAREN)) {
                advance();
                return subquery;
            }
            pos = save;
        }
        // (a JOIN b) — 괄호로 묶은 조인. 안쪽 조인은 <b>소스 자신</b>이 든다.
        advance();
        Expression inner = tableSource();
        List<Expression> innerJoins = joins();
        if (!innerJoins.isEmpty()) {
            inner.set("joins", innerJoins);
        }
        expect(TokenType.R_PAREN, "테이블 소스 닫는 괄호");
        Subquery wrapper = new Subquery();
        wrapper.set("this", inner);
        return wrapper;
    }

    /**
     * {@code PIVOT(SUM(x) FOR y IN ('a','b'))} — 여러 개가 이어 붙을 수 있다.
     *
     * <p>{@code IN} 목록의 값이 곧 출력 컬럼 이름이 된다. 이 절을 못 읽으면 뒤따르는 별칭·조인이
     * 통째로 문법 오류로 보인다.
     */
    private List<Expression> pivots() {
        List<Expression> pivots = new ArrayList<>();
        while ((peek().isKeyword("PIVOT") || peek().isKeyword("UNPIVOT"))
                && peek(1).type() == TokenType.L_PAREN) {
            int mark = pos;
            boolean unpivot = peek().isKeyword("UNPIVOT");
            advance();
            advance();
            Pivot pivot = new Pivot();
            pivot.set("unpivot", unpivot);
            pivot.set("expressions", pivotMeasures());
            expectKeyword("FOR");
            // 대상은 컬럼 하나다. 식으로 읽으면 뒤따르는 `IN (…)` 을 술어로 삼켜 버린다.
            Expression field = postfix();
            expectKeyword("IN");
            List<Expression> values = pivotValues();
            expect(TokenType.R_PAREN, "PIVOT 닫는 괄호");
            In in = new In();
            in.set("this", field);
            in.set("expressions", values);
            pivot.set("fields", new ArrayList<>(List.of(in)));
            // 출력 컬럼 이름 — PIVOT 은 값(또는 그 별칭)이 컬럼이 된다. UNPIVOT 은 반대로 컬럼을
            // 값으로 접으므로 여기서 새로 생기는 컬럼이 없다.
            if (!unpivot) {
                List<Expression> columns = new ArrayList<>();
                for (Expression value : values) {
                    Expression name = pivotColumnName(value);
                    if (name == null) {
                        columns = null;
                        break;
                    }
                    columns.add(name);
                }
                if (columns != null) pivot.set("columns", columns);
            }
            // 별칭은 소스가 아니라 <b>이 pivot</b> 에 붙는다 — 여러 개가 이어 붙으면 각각 제
            // 별칭을 가진다.
            TableAlias alias = tableAlias();
            if (alias != null) {
                pivot.set("alias", alias);
            }
            pivots.add(spanned(mark, pivot));
        }
        return pivots;
    }

    /**
     * {@code IN} 항이 만들 출력 컬럼 이름 — 별칭이 있으면 별칭, 없으면 값 자체가 이름이 된다.
     * 이름을 확정할 수 없는 항(식 등)이면 null 이고, 그때는 {@code columns} 를 아예 달지 않는다.
     */
    private static Expression pivotColumnName(Expression value) {
        if (value instanceof PivotAlias aliased) return aliased.node("alias");
        if (!(value instanceof Literal literal)) return null;
        Identifier name = new Identifier();
        name.set("this", literal.value());
        // 값이 그대로 컬럼 이름이 되므로, 맨몸으로 쓸 수 없는 글자면 인용된 이름이다(`1`, `has space`).
        name.set("quoted", !SAFE_IDENTIFIER.matcher(literal.value()).matches());
        return name;
    }

    /**
     * {@code IN} 목록. 항마다 별칭이 붙을 수 있고({@code IN ('1' AS 일월)}), <b>그 별칭이 곧 출력 컬럼
     * 이름</b>이다. 별칭을 모르는 목록 파서로 읽으면 그 자리에서 문법 오류가 난다.
     */
    private List<Expression> pivotValues() {
        expect(TokenType.L_PAREN, "PIVOT IN 여는 괄호");
        List<Expression> values = new ArrayList<>();
        do {
            Expression value = expression();
            Identifier alias = pivotValueAlias();
            if (alias != null) {
                PivotAlias aliased = new PivotAlias();
                aliased.set("this", value);
                aliased.set("alias", alias);
                value = aliased;
            }
            values.add(value);
        } while (match(TokenType.COMMA));
        expect(TokenType.R_PAREN, "PIVOT IN 닫는 괄호");
        return values;
    }

    /** {@code AS} 는 생략할 수 있다 — 투영 별칭과 같은 규칙으로 읽는다. */
    private Identifier pivotValueAlias() {
        boolean explicit = matchKeyword("AS");
        if (!explicit && !(at(TokenType.IDENTIFIER) || at(TokenType.QUOTED_IDENTIFIER))) return null;
        if (!explicit && !canStartAlias()) return null;
        return aliasIdentifier();
    }

    /** 맨몸으로 쓸 수 있는 식별자 — 첫 글자는 ASCII 문자나 밑줄이고 나머지는 낱말 글자다. */
    private static final Pattern SAFE_IDENTIFIER =
            Pattern.compile("^[_a-zA-Z]\\w*$",
                    Pattern.UNICODE_CHARACTER_CLASS);

    /**
     * {@code UNPIVOT((c1, c2) FOR …)} 처럼 측정 자리를 괄호로 묶기도 한다. <b>괄호를 벗기지 않는다</b> —
     * 하나면 괄호 자체가, 여럿이면 튜플이 측정값 하나다.
     */
    private List<Expression> pivotMeasures() {
        if (at(TokenType.L_PAREN) && !looksLikeQuery()) {
            int mark = pos;
            List<Expression> grouped = parenthesizedList();
            Expression one;
            if (grouped.size() == 1) {
                Paren paren = new Paren();
                paren.set("this", grouped.get(0));
                one = paren;
            } else {
                Tuple tuple = new Tuple();
                tuple.set("expressions", grouped);
                one = tuple;
            }
            List<Expression> measures = new ArrayList<>();
            measures.add(spanned(mark, one));
            return measures;
        }
        List<Expression> measures = new ArrayList<>();
        do {
            measures.add(aliased(expression()));
        } while (match(TokenType.COMMA));
        return measures;
    }

    private Table table() {
        int mark = pos;
        return spanned(mark, tableInner());
    }

    private Table tableInner() {
        List<Identifier> parts = new ArrayList<>();
        parts.addAll(pathParts(identifier()));
        while (match(TokenType.DOT)) {
            parts.addAll(pathParts(identifier()));
        }
        if (at(TokenType.L_PAREN) && !dialect.parenAfterTableIsIndexHint() && !atTableHintsWithoutWith()) {
            // db.foo() — 행을 돌려주는 함수. 이름이 아니라 호출이라 인자를 읽어야 한다.
            Table function = new Table();
            function.set("this", functionCall(parts.get(parts.size() - 1)));
            if (parts.size() >= 2) {
                function.set("db", parts.get(parts.size() - 2));
            }
            return function;
        }
        foldInformationSchema(parts);
        Table table = new Table();
        // 오른쪽부터 this ← db ← catalog. 스키마가 없으니 이 규약이 유일한 해석이다.
        int last = parts.size() - 1;
        table.set("this", parts.get(last));
        if (last >= 1) {
            table.set("db", parts.get(last - 1));
        }
        if (last >= 2) {
            table.set("catalog", parts.get(last - 2));
        }
        if (last >= 3) {
            throw new ParseException("테이블 한정자가 4단계 이상이다: " + parts.size());
        }
        return table;
    }

    /** {@code proj.ds.INFORMATION_SCHEMA.view} 의 {@code ds.INFORMATION_SCHEMA} 를 db 한 칸으로 접는다. */
    private void foldInformationSchema(List<Identifier> parts) {
        if (parts.size() != 4 || !dialect.informationSchemaUnderDataset()
                || !"INFORMATION_SCHEMA".equalsIgnoreCase(parts.get(2).name())) {
            return;
        }
        Identifier dataset = parts.get(1);
        Identifier schema = parts.get(2);
        Identifier folded = Identifier.of(dataset.name() + "." + schema.name(),
                dataset.quoted() || schema.quoted());
        // 두 칸을 덮는 원문 구간을 물려준다 — 없으면 span 편집이 이 이름을 고칠 자리를 못 찾는다.
        // span 없는 dataset 은 schema 와 한 백틱 토큰이라 schema 의 span 이 둘을 다 덮는다.
        if (schema.hasSpan()) {
            ((Expression) folded).span(dataset.hasSpan() ? dataset.start() : schema.start(), schema.end());
        }
        parts.set(1, folded);
        parts.remove(2);
    }

    /**
     * bigquery 의 {@code `proj.ds.tbl`} 은 이름 하나가 아니라 세 칸이다. 안 가르면 점이 든
     * 테이블 하나를 참조하는 것으로 읽혀 카탈로그 검증이 실재하지 않는 이름을 본다.
     */
    private List<Identifier> pathParts(Identifier name) {
        if (!dialect.quotedIdentifierIsPath() || !name.quoted() || !name.name().contains(".")) {
            return List.of(name);
        }
        List<Identifier> parts = new ArrayList<>();
        for (String piece : name.name().split("\\.")) {
            parts.add(Identifier.of(piece, true));
        }
        // 마지막 조각이 토큰 전체의 span 을 갖고 앞 조각들은 span 이 없다(Table.qualifiersInNameToken).
        // 조각마다 토큰 안쪽 구간을 주면 그 자리에 끼운 글이 백틱 안으로 들어가고, span 이 아예 없으면 권한
        // 셰이핑이 감쌀 자리를 못 잡아 mandatory 는 거부되고 best-effort 는 조용히 빠진다.
        if (name.hasSpan()) {
            ((Expression) parts.get(parts.size() - 1)).span(name.start(), name.end());
        }
        return parts;
    }

    private TableAlias tableAlias() {
        return tableAlias(false);
    }

    /** @param ofTable 테이블의 별칭인가 — 그 뒤의 괄호는 방언에 따라 컬럼 목록이 아니라 힌트다. */
    private TableAlias tableAlias(boolean ofTable) {
        int mark = pos;
        return spanned(mark, tableAliasInner(ofTable));
    }

    private TableAlias tableAliasInner(boolean ofTable) {
        boolean explicit = matchKeyword("AS");
        if (!explicit && !canStartAlias()) {
            return null;
        }
        TableAlias alias = new TableAlias();
        alias.set("this", aliasIdentifier());
        boolean hint = ofTable && (dialect.parenAfterTableIsIndexHint() || atTableHintsWithoutWith());
        if (!hint && at(TokenType.L_PAREN)) {
            alias.set("columns", parenthesizedIdentifiers());
        }
        return alias;
    }

    private List<Expression> joins() {
        List<Expression> joins = new ArrayList<>();
        while (true) {
            int commaMark = pos;
            if (match(TokenType.COMMA)) {
                Join join = new Join();
                join.set("this", tableSource());
                join.set("kind", dialect.commaJoinKind());
                joins.add(spanned(commaMark, join));
                continue;
            }
            int applyMark = pos;
            // Spark `LATERAL VIEW [OUTER] explode(arr) e AS c` — 조인 키워드가 없어 안 읽으면
            // 그 자리에서 문장이 끝난 것으로 보인다.
            if (peek().isKeyword("LATERAL") && peek(1).isKeyword("VIEW")) {
                advance();
                advance();
                Lateral lateral = new Lateral();
                if (matchKeyword("OUTER")) {
                    lateral.set("outer", true);
                }
                lateral.set("view", true);
                lateral.set("this", expression());
                TableAlias viewAlias = tableAlias();
                if (viewAlias != null) {
                    lateral.set("alias", viewAlias);
                }
                if (matchKeyword("AS")) {
                    List<Expression> columns = new ArrayList<>();
                    do {
                        columns.add(identifier());
                    } while (match(TokenType.COMMA));
                    lateral.set("columns", columns);
                }
                Join view = new Join();
                view.set("this", spanned(applyMark, lateral));
                joins.add(spanned(applyMark, view));
                continue;
            }
            // CROSS/OUTER APPLY — 좌변의 각 행마다 우변을 다시 계산한다. 조인 키워드가 아니라
            // 안 읽으면 그 자리에서 문장이 끝난 것으로 보인다.
            if ((peek().isKeyword("CROSS") || peek().isKeyword("OUTER")) && peek(1).isKeyword("APPLY")) {
                boolean cross = peek().isKeyword("CROSS");
                advance();
                advance();
                Lateral lateral = new Lateral();
                lateral.set("this", tableSource());
                lateral.set("cross_apply", cross);
                Join join = new Join();
                join.set("this", spanned(applyMark, lateral));
                joins.add(spanned(applyMark, join));
                continue;
            }
            // ClickHouse `[LEFT] ARRAY JOIN arr AS x` — 조인이 아니라 배열을 행으로 펴는 절이다.
            // 안 읽으면 ARRAY 가 별칭으로 먹히고 뒤가 통째로 크로스 조인이 된다.
            if (dialect.arrayJoinClause()
                    && (peek().isKeyword("ARRAY")
                        || (peek().isKeyword("LEFT") && peek(1).isKeyword("ARRAY")))) {
                int arrayMark = pos;
                boolean left = peek().isKeyword("LEFT");
                if (left) {
                    advance();
                }
                advance();
                expectKeyword("JOIN");
                Join arrayJoin = new Join();
                List<Expression> exploded = new ArrayList<>();
                do {
                    exploded.add(aliased(expression()));
                } while (match(TokenType.COMMA));
                arrayJoin.set("expressions", exploded);
                arrayJoin.set("array", true);
                if (left) {
                    arrayJoin.set("side", "LEFT");
                }
                joins.add(spanned(arrayMark, arrayJoin));
                continue;
            }
            String side = null;
            String kind = null;
            int save = pos;
            // ClickHouse 조인 수식어. 예약하지 않으면 ASOF·ANY 가 좌변의 <b>별칭</b>이 되고
            // 조인의 종류가 조용히 사라진다. GLOBAL 은 분산 실행 방식을 바꾼다.
            String modifier = null;
            if (dialect.globalJoinModifier()) {
                StringBuilder modifiers = new StringBuilder();
                while (peek().isKeyword("GLOBAL") || peek().isKeyword("ANY")
                        || peek().isKeyword("ASOF") || (peek().isKeyword("ALL") && peek(1).isKeyword("JOIN"))) {
                    if (modifiers.length() > 0) {
                        modifiers.append(' ');
                    }
                    modifiers.append(peek().text());
                    advance();
                }
                if (modifiers.length() > 0) {
                    modifier = modifiers.toString();
                }
            }
            // side·kind 는 원문 철자를 지킨다 — 재생성이 대소문자를 바꾸지 않게.
            if (peek().isKeyword("CROSS") || peek().isKeyword("NATURAL") || peek().isKeyword("INNER")) {
                kind = peek().text();
                advance();
            } else if (peek().isKeyword("LEFT") || peek().isKeyword("RIGHT") || peek().isKeyword("FULL")) {
                side = peek().text();
                advance();
            }
            if (peek().isKeyword("OUTER")) {
                // 원문 철자 그대로 — 재생성이 대소문자를 바꾸지 않게.
                kind = peek().text();
                advance();
            }
            if (!matchKeyword("JOIN")) {
                pos = save;
                return joins;
            }
            Join join = new Join();
            join.set("this", tableSource());
            if (matchKeyword("ON")) {
                join.set("on", expression());
            } else if (matchKeyword("USING")) {
                expect(TokenType.L_PAREN, "USING 여는 괄호");
                List<Expression> using = new ArrayList<>();
                do {
                    using.add(identifier());
                } while (match(TokenType.COMMA));
                expect(TokenType.R_PAREN, "USING 닫는 괄호");
                join.set("using", using);
            }
            join.set("side", side);
            join.set("kind", kind);
            join.set("modifier", modifier);
            joins.add(spanned(save, join));
        }
    }

    // ── 식 — 우선순위 사다리 ──────────────────────────────────────────

    public Expression expression() {
        int mark = pos;
        return spanned(mark, nested(this::expressionInner));
    }

    private Expression expressionInner() {
        return or();
    }

    private List<Expression> expressionList() {
        List<Expression> items = new ArrayList<>();
        do {
            items.add(expression());
        } while (match(TokenType.COMMA));
        return items;
    }

    private Expression or() {
        int mark = pos;
        return spanned(mark, orInner());
    }

    private Expression orInner() {
        int mark = pos;
        Expression left = xor();
        while (matchKeyword("OR")) {
            left = spanned(mark, binary(new Or(), left, xor()));
        }
        return left;
    }

    /** {@code XOR} 는 OR 보다 세고 AND 보다 약하다. */
    private Expression xor() {
        int mark = pos;
        Expression left = and();
        while (atWordOperator("XOR")) {
            String spelling = peek().text();
            advance();
            left = spanned(mark, binary(spelled(new Xor(), spelling), left, and()));
        }
        return left;
    }

    private Expression and() {
        int mark = pos;
        return spanned(mark, andInner());
    }

    private Expression andInner() {
        int mark = pos;
        Expression left = not();
        while (true) {
            if (matchKeyword("AND")) {
                left = spanned(mark, binary(new And(), left, not()));
            } else if (dialect.doubleAmpIsAnd() && match(TokenType.DAMP)) {
                left = spanned(mark, binary(spelled(new And(), "&&"), left, not()));
            } else {
                return left;
            }
        }
    }

    private Expression not() {
        int mark = pos;
        return spanned(mark, notInner());
    }

    private Expression notInner() {
        if (matchKeyword("NOT")) {
            Not negated = new Not();
            negated.set("this", nested(this::not));
            return negated;
        }
        return comparison();
    }

    private Expression comparison() {
        int mark = pos;
        return spanned(mark, comparisonInner());
    }

    private Expression comparisonInner() {
        int mark = pos;
        Expression left = concat();
        while (true) {
            Expression operator = comparisonOperator();
            if (operator != null) {
                left = spanned(mark, binary(operator, left, concat()));
                continue;
            }
            if (dialect.tildeIsRegexpMatch()
                    && (at(TokenType.NOT_TILDE) || at(TokenType.NOT_TILDE_STAR))) {
                Expression matcher = at(TokenType.NOT_TILDE)
                        ? spelled(new RegexpLike(), "~") : spelled(new RegexpILike(), "~*");
                advance();
                Not negatedMatch = new Not();
                negatedMatch.set("this", binary(matcher, left, concat()));
                left = spanned(mark, negatedMatch);
                continue;
            }
            boolean negated = false;
            int save = pos;
            if (matchKeyword("NOT")) {
                negated = true;
            }
            Expression predicate = trailingPredicate(left);
            if (predicate == null) {
                pos = save;
                return left;
            }
            if (negated) {
                Not wrapper = new Not();
                wrapper.set("this", predicate);
                predicate = wrapper;
            }
            left = spanned(mark, predicate);
        }
    }

    /** {@code IS} · {@code IN} · {@code LIKE} · {@code BETWEEN} — 좌변을 이미 읽은 뒤에 붙는 것들. */
    private Expression trailingPredicate(Expression left) {
        return spanFromLeft(left, trailingPredicateInner(left));
    }

    /**
     * 좌변을 이미 읽은 뒤에 붙는 술어는 <b>그 좌변부터</b> 원문을 차지한다. 연산자 위치에서
     * 시작하면 {@code a LIKE b} 를 편집할 때 {@code a} 가 남는다.
     */
    private Expression spanFromLeft(Expression left, Expression node) {
        if (node != null && left != null && left.hasSpan()) {
            spanAt(node, left.start(), tokens.get(pos - 1).end());
        }
        return node;
    }

    private Expression trailingPredicateInner(Expression left) {
        if (peek().isKeyword("IS")) {
            advance();
            boolean negated = matchKeyword("NOT");
            // `IS [NOT] DISTINCT FROM` 은 IS 가 아니라 <b>null 을 값으로 보는 비교</b>다.
            // IS 로 접으면 `DISTINCT` 가 우변 식으로 읽혀 뒤의 FROM 이 문법 오류가 된다.
            if (matchKeyword("DISTINCT")) {
                // `IS DISTINCT` 는 FROM 없이 쓰이지 않는다 — 여기서 멈추지 않으면 DISTINCT 가
                // 우변으로 먹혀 원문과 다른 질의가 조용히 나간다.
                expectKeyword("FROM");
                return binary(negated
                        ? spelled(new NullSafeEQ(), "IS NOT DISTINCT FROM")
                        : spelled(new NullSafeNEQ(), "IS DISTINCT FROM"), left, concat());
            }
            Is is = new Is();
            is.set("this", left);
            is.set("expression", isTarget());
            // 좌변부터다 — `IS NOT NULL` 만 잡으면 편집이 좌변을 남긴다.
            spanFromLeft(left, is);
            if (!negated) {
                return is;
            }
            Not wrapper = new Not();
            wrapper.set("this", is);
            return wrapper;
        }
        // ClickHouse `x GLOBAL IN (…)` — 분산 실행에서 우변을 한 번만 계산해 뿌린다.
        // 안 읽으면 그 자리에서 파싱이 멎는다. 부정은 `x GLOBAL NOT IN (…)` 으로 GLOBAL 뒤에 온다.
        boolean globalIn = dialect.globalJoinModifier() && peek().isKeyword("GLOBAL")
                && (peek(1).isKeyword("IN") || (peek(1).isKeyword("NOT") && peek(2).isKeyword("IN")));
        boolean globalNotIn = false;
        if (globalIn) {
            advance();
            globalNotIn = matchKeyword("NOT");
        }
        if (peek().isKeyword("IN")) {
            int inMark = pos;
            advance();
            In in = new In();
            if (globalIn) {
                in.set("global", true);
            }
            in.set("this", left);
            int parenMark = pos;
            expect(TokenType.L_PAREN, "IN 여는 괄호");
            // 괄호 안이 질의면 값 목록이 아니다. 다만 `((SELECT 1), 2)` 는 값 목록이고
            // `((SELECT 1) EXCEPT (SELECT 2))` 는 질의다 — 짝 괄호 <b>뒤</b>가 가른다.
            if (startsQueryStatement()) {
                Subquery wrapped = new Subquery();
                wrapped.set("this", statement());
                in.set("query", spanned(parenMark, wrapped));
            } else {
                in.set("expressions", expressionList());
            }
            expect(TokenType.R_PAREN, "IN 닫는 괄호");
            if (!globalNotIn) {
                return spanned(inMark, in);
            }
            // 좌변부터다 — 접두 NOT 으로 읽은 `x NOT IN` 과 같은 모양이 되어야 편집이 좌변을 남기지 않는다.
            spanFromLeft(left, in);
            Not wrapper = new Not();
            wrapper.set("this", in);
            return wrapper;
        }
        if (peek().isKeyword("LIKE")) {
            int mark = pos;
            advance();
            return spanned(mark, escaped(binary(new Like(), left, concat())));
        }
        // SOQL 다중 선택 picklist — `x INCLUDES ('a;b', 'c')`. 안 읽으면 그 자리에서 문장이 끝난 것으로 보인다.
        if (dialect.picklistComparisons() && (isWord(peek(), "INCLUDES") || isWord(peek(), "EXCLUDES"))) {
            int mark = pos;
            String spelling = peek().text();
            advance();
            return spanned(mark, binary(spelled(new Includes(), spelling), left, concat()));
        }
        if (peek().isKeyword("ILIKE")) {
            int mark = pos;
            advance();
            return spanned(mark, escaped(binary(new ILike(), left, concat())));
        }
        if (peek().isKeyword("SIMILAR") && isWord(peek(1), "TO")) {
            int mark = pos;
            advance();
            advance();
            return spanned(mark, binary(spelled(new RegexpLike(), "SIMILAR TO"), left, concat()));
        }
        // SQLite `GLOB` — 대소문자를 가리는 와일드카드 대조. 정규식은 아니지만 SIMILAR TO 처럼 철자로
        // 갈라 두면 재생성이 그 철자를 그대로 낸다.
        if (peek().isKeyword("REGEXP") || peek().isKeyword("RLIKE") || peek().isKeyword("GLOB")
                || atWordOperator("REGEXP") || atWordOperator("RLIKE")) {
            int mark = pos;
            String spelling = peek().text();
            advance();
            return spanned(mark, binary(spelled(new RegexpLike(), spelling), left, concat()));
        }
        if (peek().isKeyword("OVERLAPS")) {
            int mark = pos;
            advance();
            return spanned(mark, binary(new Overlaps(), left, concat()));
        }
        if (peek().isKeyword("BETWEEN")) {
            int betweenMark = pos;
            advance();
            Between between = new Between();
            between.set("this", left);
            between.set("low", concat());
            expectKeyword("AND");
            between.set("high", concat());
            return spanned(betweenMark, between);
        }
        return null;
    }

    /** {@code LIKE p ESCAPE '\\'} — 이스케이프 문자를 버리면 {@code \_} 가 임의 한 글자로 바뀐다. */
    private Expression escaped(Expression like) {
        if (matchKeyword("ESCAPE")) {
            like.set("escape", concat());
        }
        return like;
    }

    private Expression isTarget() {
        int mark = pos;
        if (matchKeyword("NULL")) {
            return spanned(mark, new Null());
        }
        if (matchKeyword("TRUE")) {
            return spanned(mark, booleanLiteral(true));
        }
        if (matchKeyword("FALSE")) {
            return spanned(mark, booleanLiteral(false));
        }
        return concat();
    }

    private Expression comparisonOperator() {
        if (dialect.legacyOuterJoinOperators()) {
            // `*=`·`=*` 는 토큰 둘이다 — 붙여 쓴 것만 외부조인이다. `=*` 를 먼저 보지 않으면 `=` 가
            // 비교로 먹히고 `*` 가 우변의 별표가 되어 에러 없이 다른 질의가 된다.
            if (at(TokenType.STAR) && peek(1).type() == TokenType.EQ && adjacent(0, 1)) {
                advance();
                advance();
                return spelled(new EQ(), "*=");
            }
            if (at(TokenType.EQ) && peek(1).type() == TokenType.STAR && adjacent(0, 1)) {
                advance();
                advance();
                return spelled(new EQ(), "=*");
            }
        }
        if (match(TokenType.NULL_SAFE_EQ)) return spelled(new NullSafeEQ(), "<=>");
        // `~` 는 방언마다 뜻이 갈린다 — postgres 계열은 정규식 대조, mysql 은 비트 반전이다.
        if (dialect.tildeIsRegexpMatch()) {
            if (match(TokenType.TILDE)) return spelled(new RegexpLike(), "~");
            if (match(TokenType.TILDE_STAR)) return spelled(new RegexpILike(), "~*");
        }
        if (match(TokenType.EQ)) return new EQ();
        if (match(TokenType.NEQ)) return new NEQ();
        if (match(TokenType.GTE)) return new GTE();
        if (match(TokenType.LTE)) return new LTE();
        if (match(TokenType.GT)) return new GT();
        if (match(TokenType.LT)) return new LT();
        return null;
    }

    private Expression concat() {
        int mark = pos;
        return spanned(mark, concatInner());
    }

    private Expression concatInner() {
        int mark = pos;
        Expression left = additive();
        while (match(TokenType.DPIPE)) {
            left = spanned(mark, binary(dialect.pipesAsConcat() ? new DPipe() : new Or(), left, additive()));
        }
        return left;
    }

    private Expression additive() {
        int mark = pos;
        return spanned(mark, additiveInner());
    }

    private Expression additiveInner() {
        int mark = pos;
        Expression left = multiplicative();
        while (true) {
            if (match(TokenType.PLUS)) {
                left = spanned(mark, binary(new Add(), left, additiveOperand()));
            } else if (match(TokenType.DASH)) {
                left = spanned(mark, binary(new Sub(), left, additiveOperand()));
            } else {
                return left;
            }
        }
    }

    private Expression additiveOperand() {
        Expression operand = multiplicative();
        return dialect.labeledDurations() ? labeledDuration(operand) : operand;
    }

    private Expression multiplicative() {
        int mark = pos;
        return spanned(mark, multiplicativeInner());
    }

    private Expression multiplicativeInner() {
        int mark = pos;
        Expression left = unary();
        while (true) {
            if (at(TokenType.STAR) && !(dialect.legacyOuterJoinOperators()
                    && peek(1).type() == TokenType.EQ && adjacent(0, 1))) {
                // 붙여 쓴 `*=` 는 곱셈이 아니라 외부조인 비교다 — 여기서 먹으면 `=` 가 식 자리에 남는다.
                advance();
                left = spanned(mark, binary(new Mul(), left, unary()));
            } else if (match(TokenType.SLASH)) {
                left = spanned(mark, binary(new Div(), left, unary()));
            } else if (match(TokenType.PERCENT)) {
                left = spanned(mark, binary(new Mod(), left, unary()));
            } else if (atWordOperator("DIV")) {
                String spelling = peek().text();
                advance();
                left = spanned(mark, binary(spelled(new IntDiv(), spelling), left, unary()));
            } else if (atWordOperator("MOD")) {
                String spelling = peek().text();
                advance();
                left = spanned(mark, binary(spelled(new Mod(), spelling), left, unary()));
            } else {
                return left;
            }
        }
    }

    /** 이 자리의 낱말이 연산자인가. 뒤에 값이 오지 않으면 별칭이다 — {@code SELECT a div FROM t}. */
    private boolean atWordOperator(String word) {
        return isWord(peek(), word) && dialect.wordOperators().contains(word) && startsOperand(peek(1));
    }

    private static boolean startsOperand(Token token) {
        return switch (token.type()) {
            case IDENTIFIER, QUOTED_IDENTIFIER, STRING, NUMBER, PARAMETER, L_PAREN, DASH, PLUS -> true;
            case KEYWORD -> OPERAND_KEYWORDS.contains(token.text().toUpperCase(Locale.ROOT));
            default -> false;
        };
    }

    private Expression unary() {
        int mark = pos;
        return spanned(mark, unaryInner());
    }

    private Expression unaryInner() {
        if (peek().isKeyword("PRIOR")) {
            advance();
            Prior prior = new Prior();
            prior.set("this", nested(this::unary));
            return prior;
        }
        if (peek().isKeyword("CONNECT_BY_ROOT")) {
            advance();
            ConnectByRoot root = new ConnectByRoot();
            root.set("this", nested(this::unary));
            return root;
        }
        if (match(TokenType.DASH)) {
            Neg negated = new Neg();
            negated.set("this", nested(this::unary));
            return negated;
        }
        if (match(TokenType.PLUS)) {
            Expression operand = postfix();
            if (operand != null) {
                operand.markUnaryPlus();
            }
            return operand;
        }
        return postfix();
    }

    private Expression postfix() {
        int mark = pos;
        return spanned(mark, postfixInner());
    }

    private Expression postfixInner() {
        int mark = pos;
        Expression value = primary();
        while (true) {
            if (match(TokenType.DCOLON)) {
                Cast cast = new Cast();
                cast.set("this", value);
                cast.set("to", dataType());
                value = spanned(mark, cast);
            } else if (at(TokenType.L_BRACKET)) {
                advance();
                Bracket bracket = new Bracket();
                bracket.set("this", value);
                bracket.set("expressions", subscripts());
                expect(TokenType.R_BRACKET, "첨자 닫는 대괄호");
                value = spanned(mark, bracket);
            } else if (dialect.arrowIsJsonExtract()
                    && (at(TokenType.ARROW) || at(TokenType.DARROW)
                    || at(TokenType.HASH_ARROW) || at(TokenType.HASH_DARROW))) {
                // `->` 와 `->>` 는 꺼낸 값의 타입이 다르다 — 접으면 그 차이가 사라진다.
                boolean scalar = at(TokenType.DARROW) || at(TokenType.HASH_DARROW);
                String spelling = peek().text();
                advance();
                value = spanned(mark, binary(spelled(
                        scalar ? new JSONExtractScalar() : new JSONExtract(), spelling), value, primary()));
            } else if (peek().isKeyword("AT") && isWord(peek(1), "TIME") && isWord(peek(2), "ZONE")) {
                advance();
                advance();
                advance();
                AtTimeZone atTimeZone = new AtTimeZone();
                atTimeZone.set("this", value);
                atTimeZone.set("zone", primary());
                value = spanned(mark, atTimeZone);
            } else if (isWord(peek(), "COLLATE") && startsCollationName(peek(1))) {
                advance();
                value = spanned(mark, binary(new Collate(), value, collationName()));
            } else if (dialect.colonIsFieldAccess() && startsColonField()) {
                // `v:field.sub` — 토크나이저는 `:field` 를 바인드 자리로 읽는다. 그 자리를
                // 아는 것은 파서뿐이라 여기서 되돌린다.
                Identifier field;
                if (at(TokenType.PARAMETER)) {
                    field = Identifier.of(peek().text().substring(1), false);
                    advance();
                } else {
                    advance();
                    field = identifier();
                }
                Dot dot = new Dot();
                dot.set("this", value);
                dot.set("expression", field);
                dot.set("colon", true);
                value = spanned(mark, dot);
            } else if (match(TokenType.DOT)) {
                Dot dot = new Dot();
                dot.set("this", value);
                dot.set("expression", identifier());
                value = spanned(mark, dot);
            } else if (dialect.numericFieldAccess() && at(TokenType.NUMBER)
                    && peek().text().startsWith(".")) {
                // `tuple(a, b).1` — 토크나이저는 `.1` 을 숫자 하나로 읽는다. 원소 번호라서
                // 버리면 튜플 전체를 가리키는 다른 식이 된다.
                Dot dot = new Dot();
                dot.set("this", value);
                dot.set("expression", Identifier.of(peek().text().substring(1), false));
                advance();
                value = spanned(mark, dot);
            } else if (isJoinMark()) {
                // Oracle 외부조인 표시 `b.id(+)`. 함수 호출과 모양이 겹치므로 `(+)` 통째로만 본다.
                advance();
                advance();
                advance();
                value.set("join_mark", true);
                value = spanned(mark, value);
            } else {
                return value;
            }
        }
    }

    private static boolean startsCollationName(Token token) {
        return token.type() == TokenType.IDENTIFIER || token.type() == TokenType.QUOTED_IDENTIFIER
                || token.type() == TokenType.STRING;
    }

    // 컬럼으로 읽으면 실재하지 않는 참조가 추출된다. 철자는 그대로 둔다 — 따옴표를 바꾸면 DB 가 이름을 못 찾는다.
    private Var collationName() {
        int mark = pos;
        StringBuilder name = new StringBuilder(peek().text());
        advance();
        while (at(TokenType.DOT) && startsCollationName(peek(1))) {
            advance();
            name.append('.').append(peek().text());
            advance();
        }
        Var collation = new Var();
        collation.set("this", name.toString());
        return spanned(mark, collation);
    }

    private boolean startsColonField() {
        if (at(TokenType.PARAMETER) && peek().text().startsWith(":") && peek().text().length() > 1) {
            return true;
        }
        return at(TokenType.COLON)
                && (peek(1).type() == TokenType.IDENTIFIER || peek(1).type() == TokenType.QUOTED_IDENTIFIER);
    }

    private boolean isJoinMark() {
        return at(TokenType.L_PAREN) && peek(1).type() == TokenType.PLUS
                && peek(2).type() == TokenType.R_PAREN;
    }

    /** {@code xs[1:3]} 의 구간과 {@code m['k']} 의 첨자는 같은 대괄호 안에 온다. */
    private List<Expression> subscripts() {
        List<Expression> items = new ArrayList<>();
        do {
            int mark = pos;
            Expression index = expression();
            if (match(TokenType.COLON)) {
                Slice slice = new Slice();
                slice.set("this", index);
                slice.set("expression", expression());
                index = spanned(mark, slice);
            }
            items.add(index);
        } while (match(TokenType.COMMA));
        return items;
    }

    private Expression primary() {
        int mark = pos;
        return spanned(mark, primaryInner());
    }

    private Expression primaryInner() {
        Token token = peek();
        switch (token.type()) {
            case NUMBER -> {
                advance();
                return Literal.number(token.text());
            }
            case STRING -> {
                advance();
                Literal text = Literal.text(unquote(token.text()));
                // r'…' 의 `r`(E'…' 의 `E` 도) 은 이스케이프를 다루는 방식을 정한다 — 떼고 되돌리면 `\n` 이
                // 글자 두 개에서 줄바꿈으로 바뀐다.
                char lead = token.text().charAt(0);
                if ("rRbBeE".indexOf(lead) >= 0 && token.text().length() > 1
                        && (token.text().charAt(1) == '\'' || token.text().charAt(1) == '"')) {
                    text.set("prefix", String.valueOf(lead));
                }
                return text;
            }
            case TEMPORAL -> {
                advance();
                return word(token.text());
            }
            case PARAMETER -> {
                advance();
                Placeholder placeholder = new Placeholder();
                // ':name' 은 이름을, '$1' 은 번호를, '?' 는 아무것도 들지 않는다. 번호를 버리면
                // `$1` 과 `$2` 가 같은 node 가 되어 서로 구별되지 않는다.
                if (token.text().length() > 1
                        && (token.text().charAt(0) == ':' || token.text().charAt(0) == '$')) {
                    placeholder.set("this", token.text().substring(1));
                }
                return placeholder;
            }
            case STAR -> {
                advance();
                return starModifiers(new Star());
            }
            case L_PAREN -> {
                advance();
                // 여는 괄호를 이미 먹었다. 안이 질의일 때만 서브쿼리다 — `((1 + 2))` 처럼
                // 괄호만 겹친 식을 질의로 읽으면 평범한 산술이 문법 오류가 된다.
                if (looksLikeQuery()) {
                    Subquery subquery = new Subquery();
                    subquery.set("this", statement());
                    expect(TokenType.R_PAREN, "서브쿼리 닫는 괄호");
                    return subquery;
                }
                Expression first = expression();
                if (at(TokenType.COMMA)) {
                    List<Expression> items = new ArrayList<>();
                    items.add(first);
                    while (match(TokenType.COMMA)) {
                        items.add(expression());
                    }
                    expect(TokenType.R_PAREN, "행 생성자 닫는 괄호");
                    Tuple tuple = new Tuple();
                    tuple.set("expressions", items);
                    return tuple;
                }
                Paren paren = new Paren();
                paren.set("this", first);
                expect(TokenType.R_PAREN, "닫는 괄호");
                return paren;
            }
            case L_BRACKET -> {
                // [1, 2, 3] — 목록 리터럴. 첨자가 아니다(앞에 값이 없다).
                advance();
                Array array = new Array();
                // `[1,2]` 와 `ARRAY[1,2]` 는 쓰는 방언이 다르다 — bigquery 는 앞의 것만 받는다.
                array.set("bare", true);
                array.set("expressions", at(TokenType.R_BRACKET) ? new ArrayList<>() : expressionList());
                expect(TokenType.R_BRACKET, "목록 리터럴 닫는 대괄호");
                return array;
            }
            case L_BRACE -> {
                // {'a': 1} — struct 리터럴. 키와 값을 콜론이 가른다.
                advance();
                Struct struct = new Struct();
                struct.set("brace", true);
                List<Expression> fields = new ArrayList<>();
                if (!at(TokenType.R_BRACE)) {
                    do {
                        int fieldMark = pos;
                        PropertyEQ field = new PropertyEQ();
                        field.set("this", expression());
                        expect(TokenType.COLON, "struct 리터럴의 콜론 기호");
                        field.set("expression", expression());
                        fields.add(spanned(fieldMark, field));
                    } while (match(TokenType.COMMA));
                }
                expect(TokenType.R_BRACE, "struct 리터럴 닫는 중괄호");
                struct.set("expressions", fields);
                return struct;
            }
            case KEYWORD -> {
                return keywordPrimary(token);
            }
            case IDENTIFIER, QUOTED_IDENTIFIER -> {
                return identifierPrimary();
            }
            default -> throw misplaced("식이");
        }
    }

    private Expression keywordPrimary(Token token) {
        if (matchKeyword("NULL")) {
            return new Null();
        }
        if (matchKeyword("TRUE")) {
            return booleanLiteral(true);
        }
        if (matchKeyword("FALSE")) {
            return booleanLiteral(false);
        }
        if (matchKeyword("CASE")) {
            return caseExpression();
        }
        if (matchKeyword("CAST")) {
            expect(TokenType.L_PAREN, "CAST 여는 괄호");
            Cast cast = new Cast();
            cast.set("this", expression());
            expectKeyword("AS");
            cast.set("to", dataType());
            expect(TokenType.R_PAREN, "CAST 닫는 괄호");
            return cast;
        }
        // INTERVAL 뒤에 값이 없으면 그건 간격 리터럴이 아니라 `interval` 이라는 이름이다.
        if (peek().isKeyword("INTERVAL")) {
            Expression overExpression = intervalOverExpression();
            if (overExpression != null) {
                return overExpression;
            }
            if (startsIntervalLiteral(1)) {
                advance();
                return interval();
            }
        }
        if (peek().isKeyword("ANY") && !isNameContext(1)) {
            advance();
            Any any = new Any();
            any.set("this", primary());
            return any;
        }
        if (peek().isKeyword("ALL") && !isNameContext(1)) {
            advance();
            All all = new All();
            all.set("this", primary());
            return all;
        }
        // ARRAY[…] — 배열 생성자. 못 읽으면 `ARRAY` 라는 컬럼의 첨자로 조용히 읽힌다.
        if (peek().isKeyword("ARRAY") && peek(1).type() == TokenType.L_BRACKET) {
            advance();
            advance();
            Array array = new Array();
            array.set("expressions", at(TokenType.R_BRACKET) ? new ArrayList<>() : expressionList());
            expect(TokenType.R_BRACKET, "배열 닫는 대괄호");
            return array;
        }
        if (matchKeyword("EXISTS")) {
            expect(TokenType.L_PAREN, "EXISTS 여는 괄호");
            Exists exists = new Exists();
            exists.set("this", statement());
            expect(TokenType.R_PAREN, "EXISTS 닫는 괄호");
            return exists;
        }
        if (dialect.spacedSpecialRegisters() && peek().isKeyword("CURRENT")) {
            Expression register = specialRegister();
            if (register != null) {
                return register;
            }
        }
        // 여기까지 왔으면 이 예약어는 문법 자리를 못 채웠다. 이름으로 받는다 — 어느 예약어가
        // 어느 자리에서 식별자가 될 수 있는지는 방언마다 갈리고, 목록으로 관리하면 방언을
        // 늘릴 때마다 그 목록이 함께 갈라진다.
        return identifierPrimary();
    }

    /**
     * Db2 special register — {@code CURRENT DATE} 처럼 띄어 쓴 두 낱말이 상수 하나다. 시각 넷은
     * 밑줄 표기와 같은 node 로 접고 원문 철자만 {@code spaced} 로 남긴다. 나머지({@code CURRENT
     * SCHEMA} 등)는 이름 node 다 — 컬럼으로 읽으면 실재하지 않는 참조가 카탈로그 검증에 오른다.
     *
     * @return {@code CURRENT} 뒤가 register 이름이 아니면 {@code null} — 그때는 평범한 이름이다
     */
    private Expression specialRegister() {
        Token word = peek(1);
        if (word.type() != TokenType.IDENTIFIER && word.type() != TokenType.KEYWORD) {
            return null;
        }
        String upper = word.text().toUpperCase(Locale.ROOT);
        Supplier<Expression> temporal = switch (upper) {
            case "DATE" -> CurrentDate::new;
            case "TIME" -> CurrentTime::new;
            case "TIMESTAMP" -> CurrentTimestamp::new;
            case "USER" -> CurrentUser::new;
            default -> null;
        };
        if (temporal != null) {
            advance();
            advance();
            return temporal.get().set("spaced", true);
        }
        if (!SPECIAL_REGISTERS.contains(upper)) {
            return null;
        }
        Token current = peek();
        advance();
        advance();
        Var register = new Var();
        register.set("this", current.text() + " " + word.text());
        return register;
    }

    /**
     * Db2 labeled duration — {@code 1 DAY} · {@code 3 MONTHS} 는 {@code INTERVAL} 없이 단위를 뒤에
     * 붙인다. 산술의 우변에서만 성립한다 — {@code SELECT amt DAY} 는 여전히 별칭이다.
     */
    private Expression labeledDuration(Expression operand) {
        if ((!at(TokenType.IDENTIFIER) && !at(TokenType.KEYWORD))
                || !INTERVAL_UNITS.contains(singular(peek().text()))) {
            return operand;
        }
        int unitMark = pos;
        Var unit = new Var();
        // 원문 철자 그대로 — DAYS 를 DAY 로 접으면 재생성이 원문을 바꾼다. Db2 는 둘 다 받는다.
        unit.set("this", peek().text());
        advance();
        spanned(unitMark, unit);
        Interval interval = new Interval();
        interval.set("this", operand);
        interval.set("unit", unit);
        interval.set("labeled", true);
        if (operand.hasSpan()) {
            spanAt(interval, operand.start(), unit.end());
        }
        return interval;
    }

    /**
     * 예약어가 <b>이름으로</b> 쓰인 자리인가 — 뒤에 점이나 별칭 문법이 이어지면 그렇다.
     * {@code SELECT all.count} 의 {@code all} 은 한정자가 아니라 CTE 이름이다.
     */
    private boolean isNameContext(int ahead) {
        TokenType next = peek(ahead).type();
        return next == TokenType.DOT || next == TokenType.COMMA
                || next == TokenType.R_PAREN || next == TokenType.EOF;
    }

    private boolean startsIntervalLiteral(int ahead) {
        TokenType next = peek(ahead).type();
        return next == TokenType.STRING || next == TokenType.NUMBER;
    }

    // `INTERVAL (n) DAY`·`INTERVAL t.n * 7 DAY`·`INTERVAL -1 DAY` — 값이 식이고 바로 뒤에 단위가 올 때만 간격이다. 리터럴 길만
    // 두면 이 셋은 문장째 못 읽거나, `-1`·`+ 1` 앞에서 끊겨 `interval - 1 AS day` 로 조용히 다르게 읽힌다. 단위가 안 따라오면
    // 되돌린다: 따옴표 안 단위(`INTERVAL '3 day'`)와 `interval` 이라는 이름은 리터럴 길이 읽는다.
    private Expression intervalOverExpression() {
        int mark = pos;
        advance();
        try {
            Expression amount = additive();
            Token unit = peek();
            if ((unit.type() == TokenType.IDENTIFIER || unit.type() == TokenType.KEYWORD)
                    && INTERVAL_UNITS.contains(singular(unit.text()))) {
                advance();
                Interval interval = new Interval();
                interval.set("this", amount);
                Var var = new Var();
                var.set("this", singular(unit.text()));
                spanAt(var, unit.start(), unit.end());
                interval.set("unit", var);
                return interval;
            }
        } catch (ParseException e) {
            // 식으로도 못 읽으면 리터럴 길에 맡긴다.
        }
        pos = mark;
        return null;
    }

    private Expression caseExpression() {
        Case caseExpression = new Case();
        if (!at(TokenType.KEYWORD, "WHEN")) {
            caseExpression.set("this", expression());
        }
        List<Expression> ifs = new ArrayList<>();
        while (peek().isKeyword("WHEN")) {
            int branchMark = pos;
            advance();
            If branch = new If();
            branch.set("this", expression());
            expectKeyword("THEN");
            branch.set("true", expression());
            ifs.add(spanned(branchMark, branch));
        }
        if (ifs.isEmpty()) {
            throw new ParseException("CASE 에 WHEN 이 없다");
        }
        caseExpression.set("ifs", ifs);
        if (matchKeyword("ELSE")) {
            caseExpression.set("default", expression());
        }
        expectKeyword("END");
        return caseExpression;
    }

    /** 식별자로 시작하는 것 — 컬럼 참조이거나 함수 호출이다. */
    private Expression identifierPrimary() {
        // `@v` 는 이름이 아니라 바인드 자리다. 컬럼으로 읽으면 실재하지 않는 참조가 추출된다.
        if (at(TokenType.IDENTIFIER) && peek().text().length() > 1 && peek().text().charAt(0) == '@') {
            Token token = peek();
            advance();
            Parameter parameter = new Parameter();
            Var name = new Var();
            name.set("this", token.text().substring(1));
            parameter.set("this", name);
            return parameter;
        }
        Identifier first = identifier();
        // N'…' — 유니코드 문자열. 접두를 버리면 평범한 문자열과 구별되지 않는다.
        // <b>붙어 있어야 한다</b>: 띄어 쓴 `n 'x'` 는 접두가 아니라 컬럼 n 에 붙은 문자열 별칭이다.
        if (at(TokenType.STRING) && !first.quoted() && first.name().equalsIgnoreCase("N")
                && first.hasSpan() && first.end() == peek().start()) {
            Token text = peek();
            advance();
            National national = new National();
            national.set("this", unquote(text.text()));
            return national;
        }
        if (!first.quoted() && peek().type() != TokenType.L_PAREN && peek().type() != TokenType.DOT) {
            Expression dateLiteral = dateLiteral(first);
            if (dateLiteral != null) {
                return dateLiteral;
            }
            Supplier<Expression> constant = NILADIC_CONSTANTS.get(first.name().toUpperCase(Locale.ROOT));
            if (constant != null) {
                Expression node = constant.get();
                if (node instanceof CurrentTimestamp && "SYSDATE".equalsIgnoreCase(first.name())) {
                    node.set("sysdate", true);
                }
                return node;
            }
        }
        if (at(TokenType.STRING) && !first.quoted()
                && TYPED_LITERAL_PREFIXES.contains(first.name().toUpperCase(Locale.ROOT))) {
            Token text = peek();
            advance();
            Literal value = Literal.text(unquote(text.text()));
            spanAt(value, text.start(), text.end());
            Expression typed = dialect.typedLiteral(first.name().toUpperCase(Locale.ROOT), value);
            // 방언이 조립한 node 라 자식 중 원문에 자리가 없는 것이 있다(타입 이름 node).
            // 타입 이름은 접두어 자리를 차지한다.
            for (Expression child : typed.children()) {
                if (!child.hasSpan()) {
                    spanAt(child, first.start(), first.end());
                }
            }
            return typed;
        }
        if (at(TokenType.L_PAREN)) {
            return functionCall(first);
        }

        List<Object> parts = new ArrayList<>();
        parts.add(first);
        while (match(TokenType.DOT)) {
            int starMark = pos;
            if (match(TokenType.STAR)) {
                parts.add(spanned(starMark, starModifiers(new Star())));
                break;
            }
            Identifier part = identifier();
            // ERPUSER.FN(x) — 한정된 <b>함수 호출</b>. 여기서 안 받으면 앞 부분이 컬럼 경로로
            // 읽힌 뒤 남은 '(' 에서 멎는다. Oracle 외부조인 표시 `b.id(+)` 가 같은 모양이라
            // 먼저 가른다 — 그쪽은 호출이 아니라 컬럼에 붙는 딱지다.
            if (at(TokenType.L_PAREN) && !isJoinMark()) {
                List<Identifier> qualifier = new ArrayList<>();
                for (Object each : parts) {
                    qualifier.add((Identifier) each);
                }
                return qualifiedFunctionCall(qualifier, part);
            }
            parts.add(part);
        }
        Column column = new Column();
        int last = parts.size() - 1;
        column.set("this", parts.get(last));
        if (last >= 1) {
            column.set("table", parts.get(last - 1));
        }
        if (last >= 2) {
            column.set("db", parts.get(last - 2));
        }
        if (last >= 3) {
            column.set("catalog", parts.get(last - 3));
        }
        if (last >= 4) {
            if (!dialect.relationshipPaths()) {
                throw new ParseException("컬럼 한정자가 5단계 이상이다: " + parts.size());
            }
            column.set("outer", new ArrayList<>(parts.subList(0, last - 3)));
        }
        return column;
    }

    /**
     * SOQL {@code TODAY} · {@code LAST_N_DAYS:30} — 이름 모양이지만 값이다. 컬럼으로 읽으면 실재하지 않는 참조가 카탈로그
     * 검증에 올라 문장이 거절된다.
     *
     * @return 이 방언의 날짜 낱말이 아니면 {@code null}
     */
    private Expression dateLiteral(Identifier name) {
        String upper = name.name().toUpperCase(Locale.ROOT);
        if (dialect.dateLiterals().contains(upper)) {
            return word(name.name());
        }
        if (dialect.parametricDateLiterals().contains(upper) && at(TokenType.COLON)
                && peek(1).type() == TokenType.NUMBER) {
            advance();
            Token amount = peek();
            advance();
            return word(name.name() + ":" + amount.text());
        }
        return null;
    }

    private static Var word(String text) {
        Var word = new Var();
        word.set("this", text);
        return word;
    }

    /**
     * 계약: {@code qualifier} 는 비어 있지 않다. 여는 괄호는 아직 소비하지 않은 상태로 들어온다.
     *
     * <p>한정된 이름은 사용자 함수라 내장으로 승격하지 않는다 — {@code ERPUSER.ROUND(x)} 를 내장
     * {@code ROUND} 로 들면 재생성에서 스키마가 사라져 다른 함수를 부르게 된다. 이름별 특수 구문
     * (EXTRACT · SUBSTRING …)도 같은 이유로 타지 않는다.
     */
    private Expression qualifiedFunctionCall(List<Identifier> qualifier, Identifier name) {
        if (qualifier.size() > 2) {
            throw new ParseException("함수 한정자가 4단계 이상이다: " + (qualifier.size() + 1));
        }
        int nameStart = qualifier.get(0).start();
        expect(TokenType.L_PAREN, "함수 여는 괄호");
        List<Expression> arguments = at(TokenType.R_PAREN) ? new ArrayList<>() : functionArguments();
        expect(TokenType.R_PAREN, name.name() + " 닫는 괄호");
        Expression call = anonymous(name, arguments);
        call.set("db", qualifier.get(qualifier.size() - 1));
        if (qualifier.size() >= 2) {
            call.set("catalog", qualifier.get(qualifier.size() - 2));
        }
        spanAt(call, nameStart, tokens.get(pos - 1).end());
        return functionTail(call, nameStart);
    }

    private Expression functionCall(Identifier name) {
        int nameStart = name.start();
        expect(TokenType.L_PAREN, "함수 여는 괄호");
        String upper = name.name().toUpperCase(Locale.ROOT);
        if (upper.equals("EXTRACT")) {
            return extract();
        }
        if (upper.equals("SUBSTRING") || upper.equals("SUBSTR")) {
            return substring();
        }
        if (upper.equals("TRY_CAST") || upper.equals("SAFE_CAST")) {
            TryCast cast = new TryCast();
            cast.set("this", expression());
            expectKeyword("AS");
            cast.set("to", dataType());
            expect(TokenType.R_PAREN, upper + " 닫는 괄호");
            return cast;
        }
        if (upper.equals("MULTISET")) {
            Multiset multiset = new Multiset();
            multiset.set("this", statement());
            expect(TokenType.R_PAREN, "MULTISET 닫는 괄호");
            spanAt(multiset, nameStart, tokens.get(pos - 1).end());
            return multiset;
        }
        // STRUCT(1 AS a, 'x' AS b) — 인자에 이름이 붙는다. 평범한 인자 목록으로 읽으면
        // `AS` 에서 멈춘다.
        if (upper.equals("STRUCT")) {
            Struct struct = new Struct();
            List<Expression> fields = new ArrayList<>();
            if (!at(TokenType.R_PAREN)) {
                do {
                    fields.add(aliased(expression()));
                } while (match(TokenType.COMMA));
            }
            struct.set("expressions", fields);
            expect(TokenType.R_PAREN, "STRUCT 닫는 괄호");
            spanAt(struct, nameStart, tokens.get(pos - 1).end());
            return functionTail(struct, nameStart);
        }
        // 인용한 이름은 사용자 함수다 — `"count"(x)` 를 내장 COUNT 로 들면 인용이 사라지고
        // 대소문자가 접혀 다른 함수를 부르게 된다(한정된 이름을 승격하지 않는 것과 같은 이유).
        FunctionCatalog.Entry known = name.quoted() ? null : FunctionCatalog.lookup(upper);

        List<Expression> arguments = new ArrayList<>();
        boolean distinct = matchKeyword("DISTINCT");
        if (!at(TokenType.R_PAREN)) {
            arguments = functionArguments();
        }
        // CONVERT(x USING utf8) — 두 번째 자리가 타입이 아니라 문자집합이다. 쉼표가 아니라
        // 키워드가 인자를 가르므로 목록으로 읽으면 그 자리에서 멈춘다.
        if (upper.equals("CONVERT") && arguments.size() == 1 && matchKeyword("USING")) {
            CharacterSet charset = new CharacterSet();
            Var charsetName = new Var();
            charsetName.set("this", identifier().name());
            charset.set("this", charsetName);
            Cast cast = new Cast();
            cast.set("this", arguments.get(0));
            cast.set("to", charset);
            expect(TokenType.R_PAREN, "CONVERT 닫는 괄호");
            spanAt(cast, nameStart, tokens.get(pos - 1).end());
            return functionTail(cast, nameStart);
        }
        // 인자 뒤에 붙는 정렬·구분자. 질의의 ORDER BY 와 문법이 같아 안 읽으면 그쪽으로 새고,
        // 값이라 버리면 결과 문자열의 순서·구분자가 달라진다.
        Order argumentOrder = null;
        Expression separator = null;
        if (peek().isKeyword("ORDER") && peek(1).isKeyword("BY")) {
            int orderMark = pos;
            advance();
            advance();
            argumentOrder = spanned(orderMark, orderItems());
        }
        if (peek().isKeyword("SEPARATOR")) {
            advance();
            separator = expression();
        }
        Var argumentNulls = nullTreatment();
        Expression argumentLimit = null;
        if (peek().isKeyword("LIMIT")) {
            int limitMark = pos;
            advance();
            Limit limit = new Limit();
            limit.set("expression", expression());
            argumentLimit = spanned(limitMark, limit);
        }
        if (!at(TokenType.R_PAREN)) {
            // 인자 구분자가 쉼표가 아니라 키워드인 구문(EXTRACT · SUBSTRING · CONVERT USING)은
            // 이름별 분기로 읽는다. 분기 없는 이름이 그 형태로 오면 여기서 멎는데, 함수 이름을
            // 안 실으면 "닫는 괄호가 없다" 로만 나가 어느 함수의 어느 형태가 안 읽혔는지 알 수 없다.
            throw halted(upper + "(…) 의 인자를 읽지 못했다");
        }
        advance();

        // tsql 의 날짜 단위는 이름이 아니라 문법 토큰이다 — 컬럼으로 두면 실재하지 않는
        // 참조가 카탈로그 검증에 올라간다.
        // BigQuery 는 단위가 앞이 아니라 함수마다 정해진 자리에 온다 — 같은 이름(DATE_TRUNC)이어도 앞 인자는 진짜 컬럼이다.
        Integer unitIndex = dialect.dateUnitArguments().get(upper);
        if (unitIndex != null) {
            if (unitIndex < arguments.size()) {
                arguments.set(unitIndex, datePartWord(arguments.get(unitIndex)));
            }
        } else if (DATEPART_HEADED.contains(upper) && !arguments.isEmpty()) {
            arguments.set(0, datePart(arguments.get(0)));
        }
        // SOQL FIELDS(ALL) — 인자가 컬럼이 아니라 고르는 범위의 이름이다.
        if (dialect.wordArgumentFunctions().contains(upper)) {
            arguments.replaceAll(this::datePart);
        }

        Expression call = known != null ? promoted(known, arguments, distinct) : null;
        if (call == null) {
            call = anonymous(name, distinct ? distinctArguments(arguments) : arguments);
        }
        if (argumentOrder != null) {
            call.set("order", argumentOrder);
        }
        if (separator != null) {
            call.set("separator", separator);
        }
        if (argumentNulls != null) {
            call.set("nulls", argumentNulls);
        }
        if (argumentLimit != null) {
            call.set("limit", argumentLimit);
        }
        spanAt(call, nameStart, tokens.get(pos - 1).end());
        // DISTINCT 래퍼는 인자 자리를 차지한다 — 함수 전체가 아니라.
        for (Expression child : call.children()) {
            if (!child.hasSpan() && child instanceof Distinct) {
                Expression only = child.list("expressions").isEmpty() ? null : child.list("expressions").get(0);
                if (only != null && only.hasSpan()) {
                    spanAt(child, only.start(), only.end());
                }
            }
        }
        return functionTail(call, nameStart);
    }

    /**
     * 함수 호출 뒤에 붙는 절들. 셋 다 <b>그 함수 하나</b>에만 걸리는데 안쪽 문법이 질의의
     * {@code ORDER BY}·{@code WHERE} 와 같아, 절을 안 감싸면 질의 전체 절로 읽힌다.
     */
    private Expression functionTail(Expression call, int nameStart) {
        Expression node = call;
        // ClickHouse `quantile(0.5)(x)` — 앞 괄호가 파라미터, 뒤가 인자다. 안 읽으면 뒤 괄호가
        // 어디에도 안 붙어 그 자리에서 파싱이 멎는다.
        if (dialect.parametricAggregates() && at(TokenType.L_PAREN) && node instanceof Anonymous) {
            node.set("parameters", node.list("expressions"));
            expect(TokenType.L_PAREN, "파라메트릭 집계 인자 여는 괄호");
            node.set("expressions", at(TokenType.R_PAREN) ? new ArrayList<>() : functionArguments());
            expect(TokenType.R_PAREN, "파라메트릭 집계 인자 닫는 괄호");
            spanAt(node, nameStart, tokens.get(pos - 1).end());
        }
        if (peek().isKeyword("WITHIN") && peek(1).isKeyword("GROUP")) {
            advance();
            advance();
            expect(TokenType.L_PAREN, "WITHIN GROUP 여는 괄호");
            int orderMark = pos;
            expectKeyword("ORDER");
            expectKeyword("BY");
            WithinGroup within = new WithinGroup();
            within.set("this", node);
            within.set("expression", spanned(orderMark, orderItems()));
            expect(TokenType.R_PAREN, "WITHIN GROUP 닫는 괄호");
            node = within;
            spanAt(node, nameStart, tokens.get(pos - 1).end());
        }
        // KEEP (DENSE_RANK FIRST ORDER BY …) — 그 집계가 <b>어느 행</b>의 값을 취하는지를
        // 정한다. 못 읽으면 뒤의 괄호부터 통째로 문법 오류로 보인다.
        if (isWord(peek(), "KEEP") && peek(1).type() == TokenType.L_PAREN) {
            advance();
            advance();
            Keep keep = new Keep();
            keep.set("this", node);
            Var rank = new Var();
            rank.set("this", identifier().name());
            keep.set("rank", rank);
            if (matchKeyword("FIRST")) {
                keep.set("first", true);
            } else if (matchKeyword("LAST")) {
                keep.set("first", false);
            }
            int orderMark = pos;
            expectKeyword("ORDER");
            expectKeyword("BY");
            keep.set("order", spanned(orderMark, orderItems()));
            expect(TokenType.R_PAREN, "KEEP 닫는 괄호");
            node = keep;
            spanAt(node, nameStart, tokens.get(pos - 1).end());
        }
        if (peek().isKeyword("FILTER") && peek(1).type() == TokenType.L_PAREN) {
            advance();
            advance();
            int whereMark = pos;
            expectKeyword("WHERE");
            Where where = new Where();
            where.set("this", expression());
            Filter filter = new Filter();
            filter.set("this", node);
            filter.set("expression", spanned(whereMark, where));
            expect(TokenType.R_PAREN, "FILTER 닫는 괄호");
            node = filter;
            spanAt(node, nameStart, tokens.get(pos - 1).end());
        }
        // 괄호 밖의 null 처리 절 — OVER 앞에 온다. 괄호 안에 쓴 것은 여기 오지 않고 함수 node 의
        // nulls 인자로 남는다: 자리를 잃으면 되돌릴 때 방언이 받지 않는 자리로 나간다.
        Var nulls = nullTreatment();
        if (nulls != null) {
            Expression treated = "IGNORE".equals(nulls.string("this"))
                    ? new IgnoreNulls() : new RespectNulls();
            treated.set("this", node);
            node = treated;
            spanAt(node, nameStart, tokens.get(pos - 1).end());
        }
        return at(TokenType.KEYWORD, "OVER") ? windowOver(node) : node;
    }

    /**
     * {@code IGNORE NULLS} · {@code RESPECT NULLS} 를 먹고 철자를 담은 {@code Var} 를, 없으면
     * {@code null} 을 돌려준다.
     *
     * <p><b>두 토큰을 함께 봐야 한다.</b> {@code IGNORE}·{@code RESPECT} 는 mysql 을 빼면 예약어가
     * 아니라 첫 토큰만 보고 먹으면 컬럼 별칭({@code SELECT f(x) ignore FROM t})을 삼킨다.
     */
    private Var nullTreatment() {
        for (String word : new String[]{"IGNORE", "RESPECT"}) {
            if (isWord(peek(), word) && peek(1).isKeyword("NULLS")) {
                int mark = pos;
                advance();
                advance();
                Var treatment = new Var();
                treatment.set("this", word);
                return spanned(mark, treatment);
            }
        }
        return null;
    }

    /**
     * 인자 자리에서만 성립하는 두 모양을 여기서 가른다 — 람다 {@code x -> x + 1} 과 이름 붙은
     * 인자 {@code input => v}·{@code input := v}.
     *
     * <p>람다는 <b>식으로 읽기 전에</b> 알아봐야 한다: 화살표를 JSON 접근으로도 쓰는 방언
     * (duckdb)에서는 먼저 읽으면 {@code x -> x} 가 JSON 접근이 되고 몸통이 그 뒤에 붙는다.
     */
    private List<Expression> functionArguments() {
        List<Expression> arguments = new ArrayList<>();
        do {
            int mark = pos;
            if (dialect.supportsLambda() && startsLambda()) {
                Lambda lambda = new Lambda();
                List<Expression> parameters = new ArrayList<>();
                if (match(TokenType.L_PAREN)) {
                    do {
                        parameters.add(identifier());
                    } while (match(TokenType.COMMA));
                    expect(TokenType.R_PAREN, "람다 인자 닫는 괄호");
                } else {
                    parameters.add(identifier());
                }
                expect(TokenType.ARROW, "람다 화살표");
                lambda.set("expressions", parameters);
                lambda.set("this", expression());
                arguments.add(spanned(mark, lambda));
                continue;
            }
            boolean assigned = peek(1).type() == TokenType.COLON && peek(2).type() == TokenType.EQ;
            if ((at(TokenType.IDENTIFIER) || at(TokenType.KEYWORD))
                    && (assigned || peek(1).type() == TokenType.FAT_ARROW)) {
                Kwarg named = new Kwarg();
                named.set("this", identifier());
                advance();
                if (assigned) {
                    advance();
                }
                named.set("expression", expression());
                arguments.add(spanned(mark, named));
                continue;
            }
            arguments.add(expression());
        } while (match(TokenType.COMMA));
        return arguments;
    }

    /** {@code x ->} 또는 {@code (x, y) ->} 로 시작하는가. */
    private boolean startsLambda() {
        if (at(TokenType.IDENTIFIER) && peek(1).type() == TokenType.ARROW) {
            return true;
        }
        if (!at(TokenType.L_PAREN)) {
            return false;
        }
        int ahead = 1;
        while (peek(ahead).type() == TokenType.IDENTIFIER
                && (peek(ahead + 1).type() == TokenType.COMMA
                    || peek(ahead + 1).type() == TokenType.R_PAREN)) {
            if (peek(ahead + 1).type() == TokenType.R_PAREN) {
                return peek(ahead + 2).type() == TokenType.ARROW;
            }
            ahead += 2;
        }
        return false;
    }

    private List<Expression> distinctArguments(List<Expression> arguments) {
        Distinct wrapper = new Distinct();
        wrapper.set("expressions", new ArrayList<>(arguments));
        return List.of(wrapper);
    }

    private Expression anonymous(Identifier name, List<Expression> arguments) {
        Anonymous call = new Anonymous();
        // 이름은 원문 그대로 든다 — 재생성이 대소문자를 바꾸면 안 된다.
        call.set("this", name.name());
        // 인용 여부까지 들어야 한다. 이름은 문자열이라 인용이 딸려오지 않는데, 떨어뜨리면
        // `"My Fn"(x)` 가 `My Fn(x)` 로 나가 파싱조차 안 되는 SQL 이 된다.
        if (name.quoted()) {
            call.set("quoted", true);
        }
        call.set("expressions", arguments);
        return call;
    }

    private Expression promoted(FunctionCatalog.Entry entry, List<Expression> arguments, boolean distinct) {
        Func call = entry.factory().get();
        Expression head = arguments.isEmpty() ? null : arguments.get(0);
        if (distinct && head != null) {
            // DISTINCT 는 인자 <b>전부</b>를 감싼다 — `COUNT(DISTINCT a, b)` 는 (a,b) 짝의
            // 가짓수이지 a 의 가짓수가 아니다.
            Distinct wrapper = new Distinct();
            wrapper.set("expressions", new ArrayList<>(arguments));
            head = wrapper;
            arguments = List.of(wrapper);
        }
        switch (entry.shape()) {
            case SINGLE -> {
                if (arguments.size() > 1) {
                    // CEIL(x, n)·FLOOR(x, n) 처럼 방언이 인자를 더 받기도 한다. 버리면 값이
                    // 달라지므로 승격을 포기하고 이름 그대로 든다.
                    return null;
                }
                call.set("this", head);
            }
            case HEAD_REST -> {
                call.set("this", head);
                if (arguments.size() > 1) {
                    call.set("expressions", new ArrayList<>(arguments.subList(1, arguments.size())));
                }
            }
            case ALL -> call.set("expressions", arguments.isEmpty() ? null : new ArrayList<>(arguments));
            case ROUND -> {
                call.set("this", head);
                if (arguments.size() > 1) {
                    call.set("decimals", arguments.get(1));
                }
                if (arguments.size() > 2) {
                    throw new ParseException("ROUND 인자가 " + arguments.size() + "개다");
                }
            }
        }
        return call;
    }

    /** {@code EXTRACT(<단위> FROM <식>)} — 인자 구분자가 쉼표가 아니라 키워드다. */
    private Expression extract() {
        Identifier unit = identifier();
        expectKeyword("FROM");
        Extract call = new Extract();
        Var var = new Var();
        var.set("this", unit.name().toUpperCase(Locale.ROOT));
        spanAt(var, unit.start(), unit.end());
        call.set("this", var);
        call.set("expression", expression());
        expect(TokenType.R_PAREN, "EXTRACT 닫는 괄호");
        return call;
    }

    /** {@code SUBSTRING(x FROM 1 FOR 2)} 와 {@code SUBSTRING(x, 1, 2)} 는 같은 트리다. */
    private Expression substring() {
        Substring call = new Substring();
        call.set("this", expression());
        if (matchKeyword("FROM")) {
            call.set("start", expression());
            if (matchKeyword("FOR")) {
                call.set("length", expression());
            }
        } else if (match(TokenType.COMMA)) {
            call.set("start", expression());
            if (match(TokenType.COMMA)) {
                call.set("length", expression());
            }
        }
        expect(TokenType.R_PAREN, "SUBSTRING 닫는 괄호");
        return call;
    }

    private Expression windowOver(Expression function) {
        expectKeyword("OVER");
        Window window = new Window();
        window.set("this", function);
        expect(TokenType.L_PAREN, "OVER 여는 괄호");
        if (matchKeyword("PARTITION")) {
            expectKeyword("BY");
            window.set("partition_by", expressionList());
        }
        if (peek().isKeyword("ORDER")) {
            int orderMark = pos;
            advance();
            expectKeyword("BY");
            window.set("order", spanned(orderMark, orderItems()));
        }
        if (peek().isKeyword("ROWS") || peek().isKeyword("RANGE")) {
            int specMark = pos;
            window.set("spec", spanned(specMark, windowSpec()));
        }
        expect(TokenType.R_PAREN, "OVER 닫는 괄호");
        return window;
    }

    /**
     * {@code INTERVAL '3' DAY} 와 {@code INTERVAL '3 day'} 는 같은 트리가 된다 — 단위가 문자열
     * 안에 있든 밖에 있든 의미가 같고, 상류도 같은 모양으로 접는다.
     */
    private Expression interval() {
        int valueMark = pos;
        Token text = peek();
        if (text.type() != TokenType.STRING && text.type() != TokenType.NUMBER) {
            throw new ParseException("INTERVAL 뒤에 값이 없다", text.line(), text.col());
        }
        advance();
        boolean quoted = text.type() == TokenType.STRING;
        String value = quoted ? unquote(text.text()) : text.text();
        String unit = null;
        if ((at(TokenType.IDENTIFIER) || at(TokenType.KEYWORD))
                && INTERVAL_UNITS.contains(singular(peek().text()))) {
            unit = singular(peek().text());
            advance();
        } else {
            int space = value.indexOf(' ');
            if (space > 0 && INTERVAL_UNITS.contains(singular(value.substring(space + 1)))) {
                unit = singular(value.substring(space + 1));
                value = value.substring(0, space);
            }
        }
        Interval interval = new Interval();
        // 원문이 따옴표를 안 썼으면 안 쓴 대로 든다. 상류는 언제나 문자열로 접지만, 그러면
        // 재생성이 `INTERVAL 1 DAY` 를 `INTERVAL '1' DAY` 로 바꾼다.
        Literal amount = quoted ? Literal.text(value) : Literal.number(value);
        spanAt(amount, tokens.get(valueMark).start(), tokens.get(valueMark).end());
        interval.set("this", amount);
        if (unit != null) {
            Var var = new Var();
            var.set("this", unit);
            // 단위가 문자열 안에 있었으면(`INTERVAL '3 day'`) 원문에 제 자리가 없다.
            if (pos > valueMark + 1) {
                spanAt(var, tokens.get(pos - 1).start(), tokens.get(pos - 1).end());
            }
            interval.set("unit", var);
        }
        return interval;
    }

    private static String singular(String word) {
        String upper = word.trim().toUpperCase(Locale.ROOT);
        return upper.endsWith("S") ? upper.substring(0, upper.length() - 1) : upper;
    }

    /**
     * {@code ROWS BETWEEN a PRECEDING AND b FOLLOWING} · {@code ROWS a PRECEDING}.
     * BETWEEN 이 없으면 끝 경계가 없는 것이지 CURRENT ROW 로 채워지는 것이 아니다 —
     * 채워 넣으면 원문에 없던 경계가 트리에 생긴다.
     */
    private WindowSpec windowSpec() {
        WindowSpec spec = new WindowSpec();
        spec.set("kind", peek().text());
        advance();
        boolean between = matchKeyword("BETWEEN");
        Object[] start = frameBound();
        spec.set("start", start[0]);
        spec.set("start_side", start[1]);
        if (between) {
            expectKeyword("AND");
            Object[] end = frameBound();
            spec.set("end", end[0]);
            spec.set("end_side", end[1]);
        }
        return spec;
    }

    /** @return {@code [경계값, 방향]} — 경계값은 {@code "UNBOUNDED"}/{@code "CURRENT ROW"} 문자열이거나 식. */
    private Object[] frameBound() {
        if (matchKeyword("UNBOUNDED")) {
            return new Object[]{"UNBOUNDED", boundSide()};
        }
        if (matchKeyword("CURRENT")) {
            expectKeyword("ROW");
            return new Object[]{"CURRENT ROW", null};
        }
        // BETWEEN 의 AND 를 경계값이 삼키면 안 된다 — AND 보다 아래에서 읽는다.
        Expression offset = concat();
        return new Object[]{offset, boundSide()};
    }

    private String boundSide() {
        if (peek().isKeyword("PRECEDING") || peek().isKeyword("FOLLOWING")) {
            String side = peek().text().toUpperCase(Locale.ROOT);
            advance();
            return side;
        }
        // `RANGE BETWEEN 1 AND 3` 처럼 방향을 안 쓰기도 한다 — 없는 것과 틀린 것은 다르다.
        return null;
    }

    private DataType dataType() {
        int typeMark = pos;
        Identifier name = identifier();
        DataType type = new DataType();
        String canonical = name.name().toUpperCase(Locale.ROOT);
        type.set("this", TYPE_ALIASES.getOrDefault(canonical, canonical));
        // ARRAY<INT64> · MAP<STRING, INT> — 안쪽이 길이가 아니라 <b>타입</b>이다. 못 읽으면
        // 그 타입을 쓰는 캐스트가 통째로 문법 오류로 보인다.
        if (at(TokenType.LT)) {
            advance();
            List<Expression> parameters = new ArrayList<>();
            do {
                parameters.add(structField());
            } while (match(TokenType.COMMA));
            expect(TokenType.GT, "타입 인자 닫는 꺾쇠");
            type.set("expressions", parameters);
            return spanned(typeMark, type);
        }
        if (at(TokenType.L_PAREN)) {
            advance();
            List<Expression> arguments = new ArrayList<>();
            do {
                Token token = peek();
                int paramMark = pos;
                // 길이 자리에 이름이 오기도 한다 — tsql `NVARCHAR(MAX)`. 숫자만 받으면 그 타입이
                // 통째로 못 읽히고, 이름을 숫자로 접으면 원문이 달라진다.
                if (token.type() == TokenType.NUMBER) {
                    advance();
                    DataTypeParam parameter = new DataTypeParam();
                    parameter.set("this", spanned(paramMark, Literal.number(token.text())));
                    arguments.add(spanned(paramMark, parameter));
                    continue;
                }
                if (token.type() != TokenType.IDENTIFIER && token.type() != TokenType.KEYWORD) {
                    throw new ParseException("타입 인자가 숫자도 이름도 아니다", token.line(), token.col());
                }
                advance();
                Var named = new Var();
                named.set("this", token.text());
                DataTypeParam parameter = new DataTypeParam();
                parameter.set("this", spanned(paramMark, named));
                arguments.add(spanned(paramMark, parameter));
            } while (match(TokenType.COMMA));
            expect(TokenType.R_PAREN, "타입 인자 닫는 괄호");
            type.set("expressions", arguments);
        }
        return spanned(typeMark, type);
    }

    /** 컬럼으로 읽힌 날짜 단위를 이름 node 로 되돌린다. 한정자가 붙었으면 진짜 컬럼이다. */
    private Expression datePart(Expression argument) {
        if (!(argument instanceof Column column) || column.arg("table") != null) {
            return argument;
        }
        Identifier name = (Identifier) column.node("this");
        if (name == null || name.quoted()) {
            return argument;
        }
        Var unit = new Var();
        unit.set("this", name.name());
        if (column.hasSpan()) {
            spanAt(unit, column.start(), column.end());
        }
        return unit;
    }

    /** {@link #datePart} 와 같되 {@link #DATE_UNIT_WORDS} 의 낱말만 단위로 읽고, BigQuery 의 {@code WEEK(MONDAY)} 도 단위로 읽는다. */
    private Expression datePartWord(Expression argument) {
        if (argument instanceof Anonymous call && "WEEK".equalsIgnoreCase(call.string("this"))
                && !call.flag("quoted") && call.list("expressions").size() == 1
                && call.list("expressions").get(0) instanceof Column weekday
                && weekday.arg("table") == null && weekday.node("this") instanceof Identifier day
                && !day.quoted() && WEEKDAYS.contains(day.name().toUpperCase(Locale.ROOT))) {
            Var unit = new Var();
            unit.set("this", call.string("this") + "(" + day.name() + ")");
            if (call.hasSpan()) {
                spanAt(unit, call.start(), call.end());
            }
            return unit;
        }
        if (argument instanceof Column column && column.node("this") instanceof Identifier name
                && DATE_UNIT_WORDS.contains(name.name().toUpperCase(Locale.ROOT))) {
            return datePart(argument);
        }
        return argument;
    }

    /** {@code STRUCT<a INT64>} 의 한 칸 — 이름이 붙기도 하고 타입만 오기도 한다. */
    private Expression structField() {
        int mark = pos;
        DataType field = dataType();
        // 이름 뒤에 타입이 또 오면 앞엣것이 이름이었다.
        if (at(TokenType.IDENTIFIER) || (at(TokenType.KEYWORD) && !at(TokenType.KEYWORD, "NOT"))) {
            DataType inner = dataType();
            inner.set("name", field.string("this"));
            return spanned(mark, inner);
        }
        return field;
    }

    private Expression booleanLiteral(boolean value) {
        BooleanLiteral node = new BooleanLiteral();
        node.set("this", value);
        return node;
    }

    // ── 낱개 ──────────────────────────────────────────────────────────

    private Identifier identifier() {
        int mark = pos;
        return spanned(mark, identifierInner());
    }

    private Identifier identifierInner() {
        Token token = peek();
        if (token.type() == TokenType.QUOTED_IDENTIFIER) {
            advance();
            return Identifier.of(unquote(token.text()), true);
        }
        // 예약어를 식별자 자리에서 받아 준다 — COUNT·YEAR 처럼 이름으로도 쓰이는 것이 많고,
        // 어느 예약어가 어느 자리에서 식별자가 될 수 있는지는 방언마다 다르다.
        if (token.type() == TokenType.IDENTIFIER || token.type() == TokenType.KEYWORD) {
            advance();
            return Identifier.of(token.text(), false);
        }
        throw misplaced("식별자가");
    }

    private String unquote(String text) {
        TokenizerConfig config = dialect.tokenizerConfig();
        return config.backslashOnlyEscapes() ? backslashUnquote(text) : standardUnquote(text, config);
    }

    /**
     * GoogleSQL 인용 → 값. 접두 없는 문자열과 식별자는 이스케이프를 풀어 값 그대로가 된다. {@code r'…'}·{@code b'…'} 는
     * 안쪽 원문 그대로다 — raw 는 원문이 곧 값이고, bytes 를 풀면 바이트가 글자가 되어 되돌릴 때 UTF-8 로 다시
     * 인코딩된 다른 값이 된다. 되돌리는 쪽이 {@link Dialect#stringLiteral(String, String)} 이라 둘이 짝이다.
     */
    private static String backslashUnquote(String text) {
        boolean prefixed = text.length() > 2 && "rRbB".indexOf(text.charAt(0)) >= 0
                && (text.charAt(1) == '\'' || text.charAt(1) == '"');
        String quoted = prefixed ? text.substring(1) : text;
        char open = quoted.charAt(0);
        int width = open != '`' && quoted.length() >= 6
                && quoted.charAt(1) == open && quoted.charAt(2) == open ? 3 : 1;
        if (quoted.length() < 2 * width) {
            return text;
        }
        String inner = quoted.substring(width, quoted.length() - width);
        return prefixed ? inner : decodeBackslashes(inner);
    }

    // 못 읽는 이스케이프는 글자 그대로 둔다 — DB 가 거절할 문장이라 값이 맞을 필요가 없다.
    private static String decodeBackslashes(String inner) {
        StringBuilder out = new StringBuilder(inner.length());
        int i = 0;
        while (i < inner.length()) {
            char c = inner.charAt(i++);
            if (c != '\\' || i >= inner.length()) {
                out.append(c);
                continue;
            }
            char escape = inner.charAt(i++);
            int digits = switch (escape) {
                case 'x', 'X' -> 2;
                case 'u' -> 4;
                case 'U' -> 8;
                default -> escape >= '0' && escape <= '7' ? 3 : 0;
            };
            if (digits > 0) {
                boolean octal = escape >= '0' && escape <= '7';
                int from = octal ? i - 1 : i;
                int code = from + digits <= inner.length() ? parseCode(inner.substring(from, from + digits), octal) : -1;
                if (code < 0) {
                    out.append('\\').append(escape);
                } else {
                    out.appendCodePoint(code);
                    i = from + digits;
                }
                continue;
            }
            out.append(switch (escape) {
                case 'a' -> '\u0007';
                case 'b' -> '\b';
                case 'f' -> '\f';
                case 'n' -> '\n';
                case 'r' -> '\r';
                case 't' -> '\t';
                case 'v' -> '\u000B';
                default -> escape;
            });
        }
        return out.toString();
    }

    private static int parseCode(String digits, boolean octal) {
        int radix = octal ? 8 : 16;
        long code = 0;
        for (int k = 0; k < digits.length(); k++) {
            int digit = Character.digit(digits.charAt(k), radix);
            if (digit < 0) {
                return -1;
            }
            code = code * radix + digit;
        }
        return code <= Character.MAX_CODE_POINT ? (int) code : -1;
    }

    /**
     * 인용 → 값. 겹친 닫는 부호만 하나로 벗기고 역슬래시는 원문 그대로 둔다 — 되돌리는 쪽이
     * {@link Dialect#stringLiteral(String, String)} 이라 둘이 짝이다.
     */
    private static String standardUnquote(String text, TokenizerConfig config) {
        if (text.length() < 2) {
            return text;
        }
        // r'…' · b'…' · E'…' — 접두를 벗기고 나머지를 평소대로 읽는다.
        String prefix = null;
        if ("rRbBeE".indexOf(text.charAt(0)) >= 0 && (text.charAt(1) == '\'' || text.charAt(1) == '"')) {
            prefix = text.substring(0, 1);
            text = text.substring(1);
        }
        // Oracle 대체 인용 q'[…]' — 안쪽에서는 홑따옴표가 이스케이프 없이 그대로 값이다.
        if (prefix == null && text.length() >= 4 && (text.charAt(0) == 'q' || text.charAt(0) == 'Q')
                && text.charAt(1) == '\'') {
            return text.substring(3, text.length() - 2);
        }
        char open = text.charAt(0);
        char close = text.charAt(text.length() - 1);
        String inner = text.substring(1, text.length() - 1);
        boolean string = config.identifierQuotes().stream().noneMatch(quote -> quote.open() == open);
        boolean pairs = string && config.backslashEscapesIn(prefix);
        // ⚠️ 역슬래시 짝은 풀지 않는다 — \' 를 ' 로 풀면 '\\''…' 의 값이 \'… 가 되어, 되쓴 '\''…' 를 DB 가 \' 뒤에서
        // 닫고 나머지를 SQL 로 실행한다. 짝 밖의 겹친 닫는 부호만 하나로 벗긴다(대괄호도 닫는 쪽만 겹친다).
        StringBuilder value = new StringBuilder(inner.length());
        for (int i = 0; i < inner.length(); i++) {
            char c = inner.charAt(i);
            value.append(c);
            if (pairs && c == '\\' && i + 1 < inner.length()) {
                value.append(inner.charAt(++i));
            } else if (c == close && i + 1 < inner.length() && inner.charAt(i + 1) == close) {
                i++;
            }
        }
        return value.toString();
    }

    /**
     * 연산자의 원문 철자를 node 에 실어 둔다. 같은 뜻을 방언마다 다른 글자로 쓰는 것들이라
     * ({@code ~} 와 {@code REGEXP}, {@code <=>} 와 {@code IS NOT DISTINCT FROM}) 생성기가
     * 방언을 되물으면 그 자리마다 방언 분기가 생긴다.
     */
    private static Expression spelled(Expression operator, String spelling) {
        return operator.set("op", spelling);
    }

    private Expression binary(Expression operator, Expression left, Expression right) {
        operator.set("this", left);
        operator.set("expression", right);
        return operator;
    }

    // ── 쓰기·정의·권한 문장 ───────────────────────────────────────────

    /** 쓰기 대상 뒤에서 다음 절을 여는 낱말. 이 방언들에서 예약어가 아니라 이름으로 토큰화되어 별칭으로 먹힌다. */
    private static final Set<String> WRITE_ALIAS_STOPS = Set.of("SET", "OUTPUT", "RETURNING");

    /** 세미콜론 없이 이어 쓴 다음 문장(T-SQL 배치)을 여는 낱말. */
    private static final Set<String> STATEMENT_STARTS = Set.of(
            "SELECT", "WITH", "INSERT", "UPDATE", "DELETE", "MERGE", "UPSERT", "TRUNCATE", "CREATE", "ALTER",
            "DROP", "GRANT", "REVOKE", "EXEC", "EXECUTE", "DECLARE", "SET", "COMMIT", "ROLLBACK", "CALL");

    private static final Set<String> KIND_MODIFIERS = Set.of(
            "TEMPORARY", "TEMP", "GLOBAL", "LOCAL", "UNLOGGED", "VOLATILE", "TRANSIENT", "SECURE", "RECURSIVE",
            "MATERIALIZED", "FOREIGN", "EXTERNAL", "PUBLIC", "PRIVATE", "UNIQUE", "CLUSTERED", "NONCLUSTERED",
            "BITMAP", "FULLTEXT", "SPATIAL", "SHARED", "TRUSTED", "PROCEDURAL", "DYNAMIC", "STREAMING", "LIVE");

    private static final Set<String> KIND_NOUNS = Set.of(
            "TABLE", "VIEW", "INDEX", "SCHEMA", "DATABASE", "SEQUENCE", "FUNCTION", "PROCEDURE", "PROC", "TRIGGER",
            "USER", "ROLE", "LOGIN", "GROUP", "TYPE", "EXTENSION", "SERVER", "DIRECTORY", "SYNONYM", "TABLESPACE",
            "DOMAIN", "PACKAGE", "EVENT", "POLICY", "RULE", "STAGE", "STREAM", "TASK", "PIPE", "WAREHOUSE",
            "DICTIONARY", "SECRET", "MACRO", "AGGREGATE", "OPERATOR", "COLLATION", "LANGUAGE", "PUBLICATION",
            "SUBSCRIPTION", "STATISTICS", "CATALOG", "CONNECTION", "INTEGRATION", "LIBRARY", "PROFILE", "DATA",
            "ROUTINE", "CREDENTIAL", "ASSEMBLY", "CERTIFICATE", "ALIAS", "VARIABLE", "MASK", "PERMISSION",
            "SHARE", "VOLUME", "MODEL", "LOCATION", "CONTEXT");

    /** 두 낱말짜리 종류의 둘째 낱말. */
    private static final Map<String, String> KIND_SECOND_WORDS = Map.of(
            "DATABASE", "LINK", "PACKAGE", "BODY", "TYPE", "BODY", "DATA", "WRAPPER");

    private static final Set<String> PRINCIPAL_KINDS = Set.of("USER", "ROLE", "LOGIN", "GROUP", "USER MAPPING");

    /** 이름 뒤 괄호가 인자 목록인 종류. */
    private static final Set<String> SIGNED_KINDS = Set.of(
            "FUNCTION", "PROCEDURE", "PROC", "AGGREGATE", "MACRO", "ROUTINE", "OPERATOR");

    private static final Set<String> TABLE_ELEMENT_STARTS = Set.of(
            "CONSTRAINT", "PRIMARY", "FOREIGN", "CHECK", "EXCLUDE", "LIKE", "FULLTEXT", "SPATIAL");

    /** 이름 하나가 아니라 뒤에 괄호·이름이 이어질 때만 테이블 제약을 여는 낱말 — {@code key int} 는 컬럼이다. */
    private static final Set<String> TABLE_ELEMENT_STARTS_IF_FOLLOWED = Set.of("UNIQUE", "INDEX", "KEY", "PERIOD");

    private static final Set<String> GRANT_KINDS = Set.of(
            "TABLE", "VIEW", "SCHEMA", "DATABASE", "SEQUENCE", "FUNCTION", "PROCEDURE", "ROUTINE", "ALL", "TABLES",
            "VIEWS", "SEQUENCES", "FUNCTIONS", "PROCEDURES", "ROUTINES", "IN", "FOREIGN", "DATA", "WRAPPER",
            "SERVER", "LANGUAGE", "LARGE", "OBJECT", "TYPE", "DOMAIN", "TABLESPACE", "WAREHOUSE", "INTEGRATION",
            "STAGE", "FUTURE", "PACKAGE", "DIRECTORY", "ACCOUNT", "CATALOG", "VOLUME", "EXTERNAL", "LOCATION",
            "USER", "ROLE", "LOGIN", "ASSEMBLY", "CERTIFICATE", "ENDPOINT", "PARAMETER", "SHARE", "MODEL");

    private Set<String> aliasStops = Set.of();

    /**
     * 쓰기·정의·권한 문장까지 읽는 문장 목록. 질의만 받는 {@link #parse()} 와 가른 이유: 그 길의 호출자는 쓰기가 문법
     * 오류로 거절되는 것에 기대고 있다.
     *
     * <p>계약: 던지지 않는다. 읽지 못한 문장은 원문째 {@link Command} 가 되고, 읽은 문장 뒤에 남은 토막은 그 문장의
     * {@code unread} 에 든다. 세미콜론 없이 이어 쓴 문장은 다음 문장을 여는 낱말에서 가른다.
     */
    public List<Expression> parseStatements() {
        List<Expression> statements = new ArrayList<>();
        while (!at(TokenType.EOF)) {
            if (match(TokenType.SEMICOLON)) {
                continue;
            }
            Expression statement = anyStatement();
            statements.add(statement);
            if (!at(TokenType.EOF) && !at(TokenType.SEMICOLON) && !STATEMENT_STARTS.contains(upperWord(peek()))) {
                Command unread = rawPart(token -> false, null);
                statement.set("unread", unread);
                if (statement.hasSpan() && unread != null) {
                    spanAt(statement, statement.start(), unread.end());
                }
            }
        }
        return statements;
    }

    private Expression anyStatement() {
        int mark = pos;
        try {
            return withinDepth(spanned(mark, nested(this::anyStatementInner)));
        } catch (RuntimeException e) {
            // 읽다 만 문장은 통째로 원문 조각이다 — 반쯤 읽은 트리는 읽지 못한 자리가 어디인지 말하지 않는다.
            pos = mark;
            aliasStops = Set.of();
            return command();
        }
    }

    private Expression anyStatementInner() {
        if (at(TokenType.KEYWORD, "WITH")) {
            With with = withClause();
            String verb = upperWord(peek());
            Expression body = Set.of("INSERT", "UPDATE", "DELETE", "MERGE").contains(verb)
                    ? anyStatementInner() : setOperation();
            body.set("with", with);
            return body;
        }
        return switch (upperWord(peek())) {
            case "INSERT", "UPSERT" -> insert();
            case "REPLACE" -> peek(1).type() == TokenType.L_PAREN ? command() : insert();
            case "UPDATE" -> update();
            case "DELETE" -> delete();
            case "MERGE" -> merge();
            case "TRUNCATE" -> truncate();
            case "DROP" -> drop();
            case "CREATE" -> create();
            case "ALTER" -> alter();
            case "GRANT" -> grant(new Grant(), "TO");
            case "REVOKE" -> grant(new Revoke(), "FROM");
            default -> startsQueryStatement() ? statementInner() : command();
        };
    }

    /** 문장 하나를 읽지 않고 원문 조각으로 든다 — 첫 토큰은 반드시 먹어 앞으로 나아간다. */
    private Command command() {
        int mark = pos;
        Command node = new Command();
        node.set("this", peek().text());
        advance();
        node.set("expression", rawUntil(token -> false, null, false));
        return spanned(mark, node);
    }

    private Insert insert() {
        Insert node = new Insert();
        node.set("verb", peek().text().toUpperCase(Locale.ROOT));
        advance();
        writeHint(node);
        if (isWord(peek(), "ALL") || isWord(peek(), "FIRST")) {
            throw unread("여러 테이블 INSERT 는");
        }
        if (matchWord("OR")) {
            node.set("alternative", identifier().name().toUpperCase(Locale.ROOT));
        }
        writeModifiers(node, "LOW_PRIORITY", "DELAYED", "HIGH_PRIORITY", "IGNORE");
        if (matchWord("OVERWRITE")) {
            node.set("overwrite", true);
        }
        if (matchKeyword("INTO")) {
            node.set("into", true);
        }
        if (isWord(peek(), "TABLE") && isNameToken(peek(1))) {
            advance();
            node.set("table", true);
        }
        if (isWord(peek(), "FUNCTION")) {
            throw unread("INSERT INTO FUNCTION 은");
        }
        Table target = objectName(false);
        if (matchKeyword("AS")) {
            int aliasMark = pos;
            TableAlias alias = new TableAlias();
            alias.set("this", identifier());
            target.set("alias", spanned(aliasMark, alias));
        }
        node.set("this", target);
        if (at(TokenType.L_PAREN) && !isQueryKeywordAfterParens(0)) {
            node.set("columns", parenthesizedIdentifiers());
        }
        output(node);
        if (isWord(peek(), "DEFAULT") && peek(1).isKeyword("VALUES")) {
            advance();
            advance();
            node.set("defaultValues", true);
        } else if (peek().isKeyword("VALUES")) {
            node.set("expression", valuesQuery());
        } else if (isWord(peek(), "SET")) {
            advance();
            node.set("expressions", assignments());
        } else if (looksLikeQuery()) {
            node.set("expression", statement());
        } else {
            throw unread("INSERT 의 값 자리는");
        }
        conflict(node);
        returning(node);
        return node;
    }

    private void conflict(Insert node) {
        int mark = pos;
        OnConflict conflict = new OnConflict();
        if (peek().isKeyword("ON") && isWord(peek(1), "CONFLICT")) {
            advance();
            advance();
            if (at(TokenType.L_PAREN)) {
                conflict.set("keys", parenthesizedList());
                if (peek().isKeyword("WHERE")) {
                    advance();
                    conflict.set("keysWhere", expression());
                }
            } else if (peek().isKeyword("ON") && isWord(peek(1), "CONSTRAINT")) {
                advance();
                advance();
                conflict.set("constraint", identifier());
            }
            expectWord("DO");
            if (matchWord("NOTHING")) {
                conflict.set("nothing", true);
            } else {
                expectWord("UPDATE");
                expectWord("SET");
                conflict.set("expressions", assignments());
                whereClause(conflict);
            }
        } else if (peek().isKeyword("ON") && isWord(peek(1), "DUPLICATE") && isWord(peek(2), "KEY")
                && isWord(peek(3), "UPDATE")) {
            for (int word = 0; word < 4; word++) {
                advance();
            }
            conflict.set("duplicate", true);
            conflict.set("expressions", assignments());
        } else {
            return;
        }
        node.set("conflict", spanned(mark, conflict));
    }

    private Update update() {
        Update node = new Update();
        advance();
        writeHint(node);
        if (matchWord("OR")) {
            node.set("alternative", identifier().name().toUpperCase(Locale.ROOT));
        }
        writeModifiers(node, "LOW_PRIORITY", "IGNORE");
        if (peek().isKeyword("TOP")) {
            node.set("top", top());
        }
        node.set("this", writeSource(true));
        expectWord("SET");
        node.set("expressions", assignments());
        output(node);
        if (peek().isKeyword("FROM")) {
            int fromMark = pos;
            advance();
            From from = new From();
            from.set("this", writeSource(true));
            node.set("from", spanned(fromMark, from));
        }
        whereClause(node);
        orderAndLimit(node);
        returning(node);
        return node;
    }

    private Delete delete() {
        Delete node = new Delete();
        advance();
        writeHint(node);
        writeModifiers(node, "LOW_PRIORITY", "QUICK", "IGNORE");
        if (peek().isKeyword("TOP")) {
            node.set("top", top());
        }
        if (!peek().isKeyword("FROM")) {
            // MySQL `DELETE t1, t2 FROM …` · T-SQL `DELETE t FROM …` · Oracle·BigQuery `DELETE t WHERE …`
            List<Expression> named = new ArrayList<>();
            do {
                named.add(writeSource(false));
            } while (match(TokenType.COMMA));
            if (peek().isKeyword("FROM")) {
                node.set("tables", named);
            } else if (named.size() == 1) {
                node.set("this", named.get(0));
            } else {
                throw unread("DELETE 대상 목록 뒤는");
            }
        }
        if (node.node("this") == null) {
            expectKeyword("FROM");
            node.set("from", true);
            node.set("this", writeSource(true));
        }
        output(node);
        if (peek().isKeyword("USING") || peek().isKeyword("FROM")) {
            node.set("usingKeyword", peek().text().toUpperCase(Locale.ROOT));
            advance();
            node.set("using", writeSource(true));
        }
        whereClause(node);
        orderAndLimit(node);
        returning(node);
        return node;
    }

    private Merge merge() {
        Merge node = new Merge();
        advance();
        writeHint(node);
        if (matchKeyword("INTO")) {
            node.set("into", true);
        }
        node.set("this", writeSource(false));
        expectKeyword("USING");
        node.set("using", writeSource(false));
        expectKeyword("ON");
        node.set("on", expression());
        List<Expression> whens = new ArrayList<>();
        while (peek().isKeyword("WHEN")) {
            whens.add(when());
        }
        if (whens.isEmpty()) {
            throw unread("WHEN 없는 MERGE 는");
        }
        node.set("expressions", whens);
        return node;
    }

    private When when() {
        int mark = pos;
        When when = new When();
        expectKeyword("WHEN");
        when.set("matched", !matchKeyword("NOT"));
        expectWord("MATCHED");
        if (matchKeyword("BY")) {
            when.set("source", identifier().name().toUpperCase(Locale.ROOT));
        }
        if (matchKeyword("AND")) {
            when.set("condition", expression());
        }
        expectKeyword("THEN");
        int actionMark = pos;
        try {
            when.set("then", mergeAction());
        } catch (ParseException e) {
            // 갈래 하나를 못 읽어도 나머지 갈래와 대상·조건은 읽은 그대로 둔다 — 못 읽은 동작만 원문 조각이다.
            pos = actionMark;
            Command raw = rawPart(token -> token.isKeyword("WHEN"), null);
            if (raw == null) {
                throw e;
            }
            when.set("then", raw);
        }
        return spanned(mark, when);
    }

    private Expression mergeAction() {
        int mark = pos;
        if (matchWord("UPDATE")) {
            expectWord("SET");
            Update update = new Update();
            if (match(TokenType.STAR)) {
                update.set("star", true);
            } else {
                update.set("expressions", assignments());
            }
            whereClause(update);
            if (isWord(peek(), "DELETE") && peek(1).isKeyword("WHERE")) {
                advance();
                int whereMark = pos;
                advance();
                Where deleteWhere = new Where();
                deleteWhere.set("this", expression());
                update.set("deleteWhere", spanned(whereMark, deleteWhere));
            }
            return spanned(mark, update);
        }
        if (matchWord("DELETE")) {
            return spanned(mark, word("DELETE"));
        }
        if (matchWord("INSERT")) {
            Insert insert = new Insert();
            if (match(TokenType.STAR)) {
                insert.set("star", true);
            } else {
                if (at(TokenType.L_PAREN)) {
                    insert.set("columns", parenthesizedIdentifiers());
                }
                if (isWord(peek(), "DEFAULT") && peek(1).isKeyword("VALUES")) {
                    advance();
                    advance();
                    insert.set("defaultValues", true);
                } else {
                    insert.set("expression", valuesQuery());
                }
            }
            whereClause(insert);
            return spanned(mark, insert);
        }
        if (matchWords("DO", "NOTHING")) {
            return spanned(mark, word("DO NOTHING"));
        }
        throw unread("MERGE 갈래의 동작은");
    }

    private TruncateTable truncate() {
        TruncateTable node = new TruncateTable();
        advance();
        if (matchWord("TABLE")) {
            node.set("table", true);
        }
        if (matchWords("IF", "EXISTS")) {
            node.set("exists", true);
        }
        List<Expression> tables = new ArrayList<>();
        do {
            tables.add(onlyObjectName());
        } while (match(TokenType.COMMA));
        node.set("expressions", tables);
        node.set("options", rawPart(token -> false, null));
        return node;
    }

    private Drop drop() {
        Drop node = new Drop();
        advance();
        String kind = objectKind();
        node.set("kind", kind);
        if (matchWords("IF", "EXISTS")) {
            node.set("exists", true);
        }
        List<Expression> names = new ArrayList<>();
        do {
            names.add(objectReference(kind));
        } while (match(TokenType.COMMA));
        node.set("expressions", names);
        if (!PRINCIPAL_KINDS.contains(nounOf(kind)) && peek().isKeyword("ON")) {
            advance();
            node.set("on", objectName(false));
        }
        node.set("options", rawPart(token -> false, null));
        return node;
    }

    private Create create() {
        Create node = new Create();
        advance();
        if (matchKeyword("OR")) {
            node.set("replace", identifier().name().toUpperCase(Locale.ROOT));
        }
        String kind = objectKind();
        node.set("kind", kind);
        if (matchWord("CONCURRENTLY")) {
            node.set("concurrently", true);
        }
        if (matchWords("IF", "NOT", "EXISTS")) {
            node.set("exists", true);
        }
        switch (nounOf(kind)) {
            case "TABLE" -> createTable(node);
            case "VIEW" -> {
                node.set("this", objectName(false));
                if (at(TokenType.L_PAREN)) {
                    node.set("columns", parenthesizedIdentifiers());
                }
                node.set("options", rawPart(token -> token.isKeyword("AS"), new ArrayList<>()));
                expectKeyword("AS");
                node.set("expression", statement());
                node.set("tail", rawPart(token -> false, null));
            }
            case "INDEX" -> {
                if (!peek().isKeyword("ON")) {
                    node.set("this", objectName(false));
                }
                expectKeyword("ON");
                node.set("on", onlyObjectName());
                node.set("options", rawPart(token -> false, new ArrayList<>()));
            }
            default -> {
                node.set("this", objectReference(kind));
                if ("SYNONYM".equals(nounOf(kind)) && peek().isKeyword("FOR")) {
                    advance();
                    node.set("for", objectName(false));
                }
                node.set("options", rawPart(token -> false, new ArrayList<>()));
            }
        }
        return node;
    }

    private void createTable(Create node) {
        node.set("this", objectName(false));
        if (peek().isKeyword("LIKE")) {
            advance();
            node.set("like", objectName(false));
        }
        if (at(TokenType.L_PAREN) && !isQueryKeywordAfterParens(0)) {
            node.set("schema", tableElements());
        }
        if (isWord(peek(), "PARTITION") && isWord(peek(1), "OF")) {
            advance();
            advance();
            node.set("partitionOf", objectName(false));
        }
        if (isWord(peek(), "CLONE")) {
            advance();
            node.set("clone", objectName(false));
        }
        node.set("options", rawPart(token -> token.isKeyword("AS"), new ArrayList<>()));
        if (matchKeyword("AS")) {
            node.set("expression", statement());
            node.set("tail", rawPart(token -> false, null));
        }
    }

    private List<Expression> tableElements() {
        expect(TokenType.L_PAREN, "테이블 정의 여는 괄호");
        Predicate<Token> elementEnd = token -> token.type() == TokenType.COMMA;
        List<Expression> elements = new ArrayList<>();
        do {
            int mark = pos;
            List<Expression> references = new ArrayList<>();
            Expression element;
            if (startsTableConstraint()) {
                element = new Constraint();
                if (peek().isKeyword("LIKE")) {
                    advance();
                    references.add(objectName(false));
                    rawUntil(elementEnd, references, true);
                } else {
                    rawUntil(elementEnd, references, true);
                }
                element.set("this", rawText(mark, pos));
            } else {
                element = new ColumnDef();
                element.set("this", identifier());
                element.set("constraints", rawUntil(elementEnd, references, true));
            }
            if (!references.isEmpty()) {
                element.set("references", references);
            }
            elements.add(spanned(mark, element));
        } while (match(TokenType.COMMA));
        expect(TokenType.R_PAREN, "테이블 정의 닫는 괄호");
        return elements;
    }

    private boolean startsTableConstraint() {
        String word = upperWord(peek());
        if (TABLE_ELEMENT_STARTS.contains(word)) {
            return true;
        }
        if (!TABLE_ELEMENT_STARTS_IF_FOLLOWED.contains(word)) {
            return false;
        }
        Token next = peek(1);
        return next.type() == TokenType.L_PAREN || isWord(next, "KEY") || isWord(next, "INDEX")
                || (isNameToken(next) && peek(2).type() == TokenType.L_PAREN);
    }

    private Alter alter() {
        Alter node = new Alter();
        advance();
        String kind = objectKind();
        node.set("kind", kind);
        if (matchWords("IF", "EXISTS")) {
            node.set("exists", true);
        }
        node.set("this", PRINCIPAL_KINDS.contains(nounOf(kind)) ? principal() : onlyObjectName());
        List<Expression> actions = new ArrayList<>();
        do {
            Command action = rawPart(token -> token.type() == TokenType.COMMA, new ArrayList<>());
            if (action == null) {
                break;
            }
            actions.add(action);
        } while (match(TokenType.COMMA));
        node.set("actions", actions);
        return node;
    }

    /** {@code GRANT}·{@code REVOKE} — 둘은 주체 앞 낱말({@code TO}·{@code FROM})만 다르다. */
    private Expression grant(Expression node, String principalWord) {
        advance();
        if (node instanceof Revoke && (isWord(peek(), "GRANT") || isWord(peek(), "ADMIN"))
                && isWord(peek(1), "OPTION") && peek(2).isKeyword("FOR")) {
            node.set("optionFor", peek().text().toUpperCase(Locale.ROOT));
            advance();
            advance();
            advance();
        }
        List<Expression> privileges = new ArrayList<>();
        do {
            privileges.add(rawWord(token -> token.type() == TokenType.COMMA || token.isKeyword("ON")
                    || isWord(token, principalWord)));
        } while (match(TokenType.COMMA));
        node.set("privileges", privileges);
        if (peek().isKeyword("ON")) {
            advance();
            List<String> kind = new ArrayList<>();
            while (GRANT_KINDS.contains(upperWord(peek())) && !endsName(peek(1), principalWord)) {
                kind.add(peek().text().toUpperCase(Locale.ROOT));
                advance();
            }
            if (!kind.isEmpty()) {
                node.set("kind", String.join(" ", kind));
            }
            if (match(TokenType.DCOLON)) {
                node.set("scoped", true);
            }
            List<Expression> securables = new ArrayList<>();
            do {
                Table securable = objectName(true);
                if (at(TokenType.L_PAREN)) {
                    securable.set("signature", parenthesizedRaw());
                }
                securables.add(securable);
            } while (match(TokenType.COMMA));
            node.set("securables", securables);
        }
        expectWord(principalWord);
        List<Expression> principals = new ArrayList<>();
        do {
            principals.add(rawWord(token -> token.type() == TokenType.COMMA || token.isKeyword("WITH")
                    || isWord(token, "GRANTED") || isWord(token, "CASCADE") || isWord(token, "RESTRICT")));
        } while (match(TokenType.COMMA));
        node.set("principals", principals);
        node.set("options", rawPart(token -> false, null));
        return node;
    }

    private static boolean endsName(Token next, String principalWord) {
        TokenType type = next.type();
        return type == TokenType.DOT || type == TokenType.COMMA || type == TokenType.EOF
                || type == TokenType.SEMICOLON || isWord(next, principalWord);
    }

    /**
     * 수식어와 명사로 된 객체 종류({@code GLOBAL TEMPORARY TABLE}). 수식어는 명사 앞에만 와서, 명사 뒤의 이름이 종류
     * 낱말과 철자가 같아도({@code TABLE type}) 이름으로 남는다.
     */
    private String objectKind() {
        List<String> words = new ArrayList<>();
        while (KIND_MODIFIERS.contains(upperWord(peek())) && !isNameContext(1)) {
            words.add(upperWord(peek()));
            advance();
        }
        String noun = upperWord(peek());
        if (!KIND_NOUNS.contains(noun)) {
            throw at(TokenType.EOF) ? halted("객체 종류가 없다") : unread("객체 종류 '" + peek().text() + "' 은");
        }
        words.add(noun);
        advance();
        String second = KIND_SECOND_WORDS.get(noun);
        if (second != null && isWord(peek(), second)) {
            words.add(second);
            advance();
        } else if ("USER".equals(noun) && isWord(peek(), "MAPPING")
                && (peek(1).isKeyword("FOR") || isWord(peek(1), "IF"))) {
            words.add("MAPPING");
            advance();
        }
        return String.join(" ", words);
    }

    /** 종류의 명사 — 수식어를 뗀 것. 두 낱말짜리 명사({@code DATABASE LINK})는 그대로다. */
    private static String nounOf(String kind) {
        for (String noun : List.of("DATABASE LINK", "PACKAGE BODY", "TYPE BODY", "DATA WRAPPER", "USER MAPPING")) {
            if (kind.endsWith(noun)) {
                return noun;
            }
        }
        return kind.substring(kind.lastIndexOf(' ') + 1);
    }

    private Expression objectReference(String kind) {
        String noun = nounOf(kind);
        if (PRINCIPAL_KINDS.contains(noun)) {
            return principal();
        }
        Table name = objectName(false);
        if (SIGNED_KINDS.contains(noun) && at(TokenType.L_PAREN)) {
            name.set("signature", parenthesizedRaw());
        }
        return name;
    }

    /** {@code ONLY t} 를 받는 이름 — postgres 는 상속 자식을 빼라는 뜻이다. */
    private Table onlyObjectName() {
        boolean only = peek().isKeyword("ONLY") && !isNameContext(1);
        if (only) {
            advance();
        }
        Table name = objectName(false);
        if (only) {
            name.set("only", true);
        }
        return name;
    }

    /**
     * 정의·권한 문장의 객체 이름. {@link #table()} 과 달리 뒤의 괄호를 함수 호출로 읽지 않는다 — 거기 오는 것은
     * 컬럼 목록·인자 목록이다.
     *
     * @param star {@code db.*}·{@code *.*}(MySQL GRANT) 를 받는다
     */
    private Table objectName(boolean star) {
        int mark = pos;
        List<Identifier> parts = new ArrayList<>();
        do {
            if (star && at(TokenType.STAR)) {
                int starMark = pos;
                advance();
                parts.add(spanned(starMark, Identifier.of("*", false)));
            } else {
                parts.addAll(pathParts(identifier()));
            }
        } while (match(TokenType.DOT));
        if (parts.size() > 3) {
            throw new ParseException("이름의 한정자가 4단계 이상이다: " + parts.size());
        }
        Table table = new Table();
        int last = parts.size() - 1;
        table.set("this", parts.get(last));
        if (last >= 1) {
            table.set("db", parts.get(last - 1));
        }
        if (last >= 2) {
            table.set("catalog", parts.get(last - 2));
        }
        return spanned(mark, table);
    }

    /** 사용자·역할 이름. {@code 'bob'@'localhost'} 처럼 붙여 쓴 조각은 이름 하나다. */
    private Var principal() {
        int mark = pos;
        Token first = peek();
        if (!isNameToken(first) && first.type() != TokenType.STRING) {
            throw at(TokenType.EOF) ? halted("주체 이름이 없다") : unread("주체 이름 '" + first.text() + "' 은");
        }
        advance();
        while (!at(TokenType.EOF) && peek().start() == tokens.get(pos - 1).end()
                && !at(TokenType.COMMA) && !at(TokenType.SEMICOLON)
                && !at(TokenType.L_PAREN) && !at(TokenType.R_PAREN)) {
            advance();
        }
        return spanned(mark, word(rawText(mark, pos)));
    }

    /** 대상 테이블 — {@code SET}·{@code OUTPUT} 이 별칭으로 먹히지 않게 막고 읽는다. */
    private Expression writeSource(boolean withJoins) {
        Set<String> outer = aliasStops;
        aliasStops = WRITE_ALIAS_STOPS;
        try {
            Expression source = tableSource();
            if (withJoins) {
                List<Expression> joins = new ArrayList<>(source.list("joins"));
                joins.addAll(joins());
                if (!joins.isEmpty()) {
                    source.set("joins", joins);
                }
            }
            return source;
        } finally {
            aliasStops = outer;
        }
    }

    /** {@code SET a = 1, (b, c) = (…)} 의 항목들 — 좌변이 컬럼이나 컬럼 묶음인 {@link EQ} 다. */
    private List<Expression> assignments() {
        List<Expression> items = new ArrayList<>();
        do {
            Expression item = expression();
            if (!(item instanceof EQ eq) || !(eq.left() instanceof Column || eq.left() instanceof Tuple
                    || eq.left() instanceof Paren)) {
                throw unread("`컬럼 = 값` 이 아닌 SET 항목은");
            }
            items.add(item);
        } while (match(TokenType.COMMA));
        return items;
    }

    /** T-SQL {@code OUTPUT inserted.a [INTO 대상 [(컬럼, …)]]} — {@code INTO} 대상도 쓰이는 테이블이다. */
    private void output(Expression node) {
        if (!isWord(peek(), "OUTPUT")) {
            return;
        }
        advance();
        node.set("output", projections());
        if (matchKeyword("INTO")) {
            node.set("outputInto", objectName(false));
            if (at(TokenType.L_PAREN)) {
                node.set("outputColumns", parenthesizedIdentifiers());
            }
        }
    }

    private void whereClause(Expression node) {
        if (peek().isKeyword("WHERE")) {
            if (isWord(peek(1), "CURRENT") && isWord(peek(2), "OF")) {
                throw unread("커서 위치 조건 WHERE CURRENT OF 는");
            }
            int mark = pos;
            advance();
            Where where = new Where();
            where.set("this", expression());
            node.set("where", spanned(mark, where));
        }
    }

    private void orderAndLimit(Expression node) {
        if (peek().isKeyword("ORDER") || peek().isKeyword("LIMIT")) {
            trailingClauses(node);
        }
    }

    private void returning(Expression node) {
        if (isWord(peek(), "RETURNING")) {
            advance();
            node.set("returning", projections());
        }
    }

    private void writeHint(Expression node) {
        String text = hints.get(pos);
        if (text != null) {
            node.set("hint", hint(text));
        }
    }

    private void writeModifiers(Expression node, String... words) {
        Set<String> allowed = Set.of(words);
        List<Expression> found = new ArrayList<>();
        while (allowed.contains(upperWord(peek())) && !isNameContext(1)) {
            int mark = pos;
            String text = upperWord(peek());
            advance();
            found.add(spanned(mark, word(text)));
        }
        if (!found.isEmpty()) {
            node.set("modifiers", found);
        }
    }

    private boolean matchWord(String word) {
        if (isWord(peek(), word)) {
            advance();
            return true;
        }
        return false;
    }

    private void expectWord(String word) {
        if (!matchWord(word)) {
            throw misplaced(word + " 가");
        }
    }

    /** 낱말이 이 순서로 이어지면 모두 먹는다. 하나라도 어긋나면 아무것도 먹지 않는다. */
    private boolean matchWords(String... words) {
        for (int index = 0; index < words.length; index++) {
            if (!isWord(peek(index), words[index])) {
                return false;
            }
        }
        for (String ignored : words) {
            advance();
        }
        return true;
    }

    private static boolean isNameToken(Token token) {
        return token.type() == TokenType.IDENTIFIER || token.type() == TokenType.QUOTED_IDENTIFIER
                || token.type() == TokenType.KEYWORD;
    }

    /** 이름·예약어 토큰의 대문자 철자. 그 밖의 토큰은 빈 문자열이다 — {@code Set.of(…).contains(null)} 은 던진다. */
    private static String upperWord(Token token) {
        return token.type() == TokenType.IDENTIFIER || token.type() == TokenType.KEYWORD
                ? token.text().toUpperCase(Locale.ROOT) : "";
    }

    /** @param topic 조사까지 붙인 말({@code 빈 항목은}) */
    private ParseException unread(String topic) {
        return halted(topic + " 읽지 않는다");
    }

    private String parenthesizedRaw() {
        expect(TokenType.L_PAREN, "여는 괄호");
        String inner = rawUntil(token -> false, null, true);
        expect(TokenType.R_PAREN, "닫는 괄호");
        return inner == null ? "" : inner;
    }

    /** {@code stop} 앞까지를 원문 조각 하나({@link Var})로 — 권한·주체 이름처럼 낱말 여럿이 한 항목인 자리. */
    private Var rawWord(Predicate<Token> stop) {
        int mark = pos;
        String text = rawUntil(stop, null, false);
        if (text == null) {
            throw unread("빈 항목은");
        }
        return spanned(mark, word(text));
    }

    /** {@code stop}·세미콜론·끝 앞까지를 읽지 않고 원문 조각으로. 넘긴 것이 없으면 null. */
    private Command rawPart(Predicate<Token> stop, List<Expression> references) {
        int mark = pos;
        String text = rawUntil(stop, references, false);
        if (text == null) {
            return null;
        }
        Command part = new Command();
        part.set("this", text);
        if (references != null && !references.isEmpty()) {
            part.set("references", references);
        }
        return spanned(mark, part);
    }

    /**
     * 괄호 깊이 0 에서 {@code stop}·세미콜론·끝 앞까지 토큰을 넘긴다.
     *
     * @param references null 이 아니면 그 사이 {@code REFERENCES 이름} 의 이름을 담는다 — 읽지 않는 조각 안에서도 다른
     *                   테이블을 가리키는 자리는 놓치지 않는다
     * @param closeStops 깊이 0 의 짝 없는 닫는 괄호에서도 멈춘다 — 괄호 안의 한 항목을 읽을 때
     * @return 넘긴 원문(토큰 사이 공백은 하나로). 넘긴 것이 없으면 null
     */
    private String rawUntil(Predicate<Token> stop, List<Expression> references, boolean closeStops) {
        int start = pos;
        int depth = 0;
        while (!at(TokenType.EOF)) {
            Token token = peek();
            if (depth == 0 && (token.type() == TokenType.SEMICOLON || stop.test(token))) {
                break;
            }
            TokenType type = token.type();
            if (type == TokenType.L_PAREN || type == TokenType.L_BRACKET || type == TokenType.L_BRACE) {
                depth++;
            } else if (type == TokenType.R_PAREN || type == TokenType.R_BRACKET || type == TokenType.R_BRACE) {
                if (depth == 0 && closeStops) {
                    break;
                }
                depth = Math.max(0, depth - 1);
            }
            if (references != null && isWord(token, "REFERENCES") && isNameToken(peek(1))) {
                advance();
                references.add(objectName(false));
                continue;
            }
            advance();
        }
        return pos == start ? null : rawText(start, pos);
    }

    /** 토큰 {@code [from, to)} 의 원문 — 토큰 사이에 공백·주석이 있던 자리는 공백 하나다. */
    private String rawText(int from, int to) {
        StringBuilder out = new StringBuilder();
        for (int index = from; index < to; index++) {
            Token token = tokens.get(index);
            if (index > from && token.start() > tokens.get(index - 1).end()) {
                out.append(' ');
            }
            out.append(token.text());
        }
        return out.toString();
    }

    // ── 원문 구간 ─────────────────────────────────────────────────────

    /** 토큰 경계가 아니라 <b>이미 아는 좌표</b>로 직접 단다. */
    private void spanAt(Expression node, int start, int end) {
        node.span(start, end);
    }

    /**
     * {@code mark} 에서 지금까지 소비한 토큰이 덮는 원문 구간을 node 에 단다.
     *
     * <p>안쪽 생산이 이미 단 구간을 바깥이 덮어쓰지만, 바깥이 토큰을 더 안 먹었으면 같은 값이라
     * 문제가 되지 않는다. 더 먹었으면 <b>바깥이 맞다</b> — 그 node 가 그만큼을 차지한 것이다.
     */
    private <T extends Expression> T spanned(int mark, T node) {
        if (node != null && pos > mark) {
            node.span(tokens.get(mark).start(), tokens.get(pos - 1).end());
        }
        return node;
    }

    // ── 커서 ──────────────────────────────────────────────────────────

    private Token peek() {
        return peek(0);
    }

    private Token peek(int ahead) {
        int at = pos + ahead;
        return at < tokens.size() ? tokens.get(at) : tokens.get(tokens.size() - 1);
    }

    /** 두 토큰 사이에 공백이 없는가 — 여러 글자 연산자를 토큰 둘로 읽는 자리에서 쓴다. */
    private boolean adjacent(int first, int second) {
        return peek(first).end() == peek(second).start();
    }

    private boolean at(TokenType type) {
        return peek().type() == type;
    }

    private boolean at(TokenType type, String keyword) {
        return peek().is(type, keyword);
    }

    private void advance() {
        if (pos < tokens.size() - 1) {
            pos++;
        }
    }

    private boolean match(TokenType type) {
        if (at(type)) {
            advance();
            return true;
        }
        return false;
    }

    private boolean matchKeyword(String keyword) {
        if (peek().isKeyword(keyword)) {
            advance();
            return true;
        }
        return false;
    }

    /** @param what 조사 "가" 로 받는 말 — 받침 없이 끝난다 */
    private void expect(TokenType type, String what) {
        if (!match(type)) {
            throw halted(what + "가 없다");
        }
    }

    /** @param subject 조사까지 붙인 말({@code 식이}) */
    private ParseException misplaced(String subject) {
        Token token = peek();
        return new ParseException(subject + (token.type() == TokenType.EOF
                ? " 올 자리에서 SQL 이 끝났다" : " 올 자리에 '" + token.text() + "'"), token.line(), token.col());
    }

    // SQL 의 끝에는 보여 줄 글자가 없다 — 토큰을 그대로 인용하면 빈 따옴표만 남아 잘린 SQL 인 줄 알 수 없다.
    private ParseException halted(String problem) {
        Token token = peek();
        return new ParseException(problem + (token.type() == TokenType.EOF
                ? " - SQL 이 여기서 끝났다" : " - '" + token.text() + "'"), token.line(), token.col());
    }

    private void expectKeyword(String keyword) {
        if (!matchKeyword(keyword)) {
            throw misplaced(keyword + " 가");
        }
    }

    /** 방언별 분기가 필요해질 때 하위 클래스가 쓴다. */
    protected Dialect dialect() {
        return dialect;
    }
}
