package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.TokenizerConfig.QuotePair;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Alias;
import com.daquv.quvi.sqlast.exp.All;
import com.daquv.quvi.sqlast.exp.And;
import com.daquv.quvi.sqlast.exp.Anonymous;
import com.daquv.quvi.sqlast.exp.Any;
import com.daquv.quvi.sqlast.exp.BareTableHint;
import com.daquv.quvi.sqlast.exp.Between;
import com.daquv.quvi.sqlast.exp.Binary;
import com.daquv.quvi.sqlast.exp.BooleanLiteral;
import com.daquv.quvi.sqlast.exp.Bracket;
import com.daquv.quvi.sqlast.exp.CTE;
import com.daquv.quvi.sqlast.exp.Case;
import com.daquv.quvi.sqlast.exp.Cast;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Compute;
import com.daquv.quvi.sqlast.exp.Connect;
import com.daquv.quvi.sqlast.exp.ConnectByRoot;
import com.daquv.quvi.sqlast.exp.Hint;
import com.daquv.quvi.sqlast.exp.IndexTableHint;
import com.daquv.quvi.sqlast.exp.Lock;
import com.daquv.quvi.sqlast.exp.TableSample;
import com.daquv.quvi.sqlast.exp.Top;
import com.daquv.quvi.sqlast.exp.WithTableHint;
import com.daquv.quvi.sqlast.exp.Array;
import com.daquv.quvi.sqlast.exp.AtTimeZone;
import com.daquv.quvi.sqlast.exp.CharacterSet;
import com.daquv.quvi.sqlast.exp.IgnoreNulls;
import com.daquv.quvi.sqlast.exp.Keep;
import com.daquv.quvi.sqlast.exp.Multiset;
import com.daquv.quvi.sqlast.exp.National;
import com.daquv.quvi.sqlast.exp.Overlaps;
import com.daquv.quvi.sqlast.exp.Parameter;
import com.daquv.quvi.sqlast.exp.ParenTableHint;
import com.daquv.quvi.sqlast.exp.RegexpILike;
import com.daquv.quvi.sqlast.exp.RegexpLike;
import com.daquv.quvi.sqlast.exp.Slice;
import com.daquv.quvi.sqlast.exp.Cube;
import com.daquv.quvi.sqlast.exp.DataType;
import com.daquv.quvi.sqlast.exp.DataTypeParam;
import com.daquv.quvi.sqlast.exp.Distinct;
import com.daquv.quvi.sqlast.exp.Exists;
import com.daquv.quvi.sqlast.exp.Extract;
import com.daquv.quvi.sqlast.exp.Fetch;
import com.daquv.quvi.sqlast.exp.Filter;
import com.daquv.quvi.sqlast.exp.From;
import com.daquv.quvi.sqlast.exp.Func;
import com.daquv.quvi.sqlast.exp.Group;
import com.daquv.quvi.sqlast.exp.GroupingSets;
import com.daquv.quvi.sqlast.exp.Having;
import com.daquv.quvi.sqlast.exp.ILike;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.If;
import com.daquv.quvi.sqlast.exp.In;
import com.daquv.quvi.sqlast.exp.Interval;
import com.daquv.quvi.sqlast.exp.Is;
import com.daquv.quvi.sqlast.exp.Join;
import com.daquv.quvi.sqlast.exp.Dot;
import com.daquv.quvi.sqlast.exp.Kwarg;
import com.daquv.quvi.sqlast.exp.Lambda;
import com.daquv.quvi.sqlast.exp.Lateral;
import com.daquv.quvi.sqlast.exp.Like;
import com.daquv.quvi.sqlast.exp.Limit;
import com.daquv.quvi.sqlast.exp.Literal;
import com.daquv.quvi.sqlast.exp.Neg;
import com.daquv.quvi.sqlast.exp.NiladicConstant;
import com.daquv.quvi.sqlast.exp.Not;
import com.daquv.quvi.sqlast.exp.Null;
import com.daquv.quvi.sqlast.exp.Offset;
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
import com.daquv.quvi.sqlast.exp.Round;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.SetOperation;
import com.daquv.quvi.sqlast.exp.Star;
import com.daquv.quvi.sqlast.exp.Struct;
import com.daquv.quvi.sqlast.exp.PropertyEQ;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Substring;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.TableAlias;
import com.daquv.quvi.sqlast.exp.TryCast;
import com.daquv.quvi.sqlast.exp.Tuple;
import com.daquv.quvi.sqlast.exp.Values;
import com.daquv.quvi.sqlast.exp.Var;
import com.daquv.quvi.sqlast.exp.Where;
import com.daquv.quvi.sqlast.exp.Window;
import com.daquv.quvi.sqlast.exp.WindowSpec;
import com.daquv.quvi.sqlast.exp.With;
import com.daquv.quvi.sqlast.exp.WithinGroup;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * AST → SQL, <b>읽은 방언 그대로</b>.
 *
 * <p>⛔ cross-dialect 생성 경로는 없다. 이 클래스는 자신을 만든 {@link Dialect} 하나만
 * 알고, 다른 dialect 를 받는 시그니처가 없다 — 금지를 문서가 아니라 타입으로 지킨다.
 *
 * <p><b>재생성은 원문을 바꾸지 않는 것이 목표다.</b> 그래서 트리가 원문의 흔적을 지고 있고
 * (식별자의 인용 여부, 숫자 리터럴의 철자, JOIN 의 {@code side}/{@code kind} 원문 철자),
 * 여기서는 그것을 <b>지어내지 않고 그대로 내보낸다</b>. 없는 절을 기본값으로 채우면 그 순간
 * 재생성이 원문과 달라진다.
 */
public class Generator {

    private final Dialect dialect;

    public Generator(Dialect dialect) {
        this.dialect = dialect;
    }

    public String generate(Expression node) {
        return sql(node);
    }

    /**
     * 인용 식별자를 <b>이 방언의 인용 부호로</b> 낸다. 토크나이저가 읽은 쌍을 그대로 되쓰므로
     * 읽기와 쓰기가 갈라질 수 없다.
     *
     * <p>⚠️ 큰따옴표로 고정하면 안 된다. mysql·bigquery·databricks 에서 {@code "…"} 는 식별자가
     * 아니라 <b>문자열</b>이라, 백틱으로 읽은 식별자가 큰따옴표로 나가면 파싱은 성공한 채 다른
     * 뜻의 SQL 이 실행된다 — 이 조각들은 {@code SqlRewrite} 로 원문에 다시 끼워지므로
     * 재생성 전체가 아니라 <b>고친 자리만</b> 조용히 틀린다.
     */
    private String quoted(String name) {
        List<QuotePair> quotes = dialect.tokenizerConfig().identifierQuotes();
        if (quotes.isEmpty()) {
            throw new IllegalStateException(dialect.token() + " 는 인용 식별자를 낼 수 없다");
        }
        QuotePair quote = quotes.get(0);
        String close = String.valueOf(quote.close());
        if (dialect.tokenizerConfig().backslashOnlyEscapes()) {
            return quote.open() + name.replace("\\", "\\\\").replace(close, "\\" + close) + quote.close();
        }
        return quote.open() + name.replace(close, close + close) + quote.close();
    }

    /** 방언이 한 node 의 표현만 갈아끼울 때 여기를 덮는다. */
    protected String sql(Expression node) {
        if (node == null) {
            return "";
        }
        if (node instanceof Identifier identifier) {
            return identifier.quoted() ? quoted(identifier.name()) : identifier.name();
        }
        if (node instanceof Literal literal) {
            return literal.isString() ? dialect.stringLiteral(literal.string("prefix"), literal.value()) : literal.value();
        }
        if (node instanceof BooleanLiteral flag) {
            return flag.flag("this") ? "TRUE" : "FALSE";
        }
        if (node instanceof Null) {
            return "NULL";
        }
        if (node instanceof Star star) {
            List<Expression> except = star.list("except");
            List<Expression> rename = star.list("rename");
            List<Expression> replace = star.list("replace");
            return "*"
                    + (except.isEmpty() ? "" : " "
                        + (star.string("exceptKeyword") == null ? "EXCEPT" : star.string("exceptKeyword"))
                        + " (" + list(except) + ")")
                    + (rename.isEmpty() ? "" : " RENAME (" + list(rename) + ")")
                    + (replace.isEmpty() ? "" : " REPLACE (" + list(replace) + ")");
        }
        if (node instanceof Placeholder placeholder) {
            String name = placeholder.string("this");
            // 숫자면 위치 인자다 — `$1`. 이름이면 `:name`.
            return name == null ? "?"
                    : (name.chars().allMatch(Character::isDigit) ? "$" : ":") + name;
        }
        if (node instanceof Column column) {
            StringBuilder outer = new StringBuilder();
            for (Expression part : column.list("outer")) {
                outer.append(sql(part)).append('.');
            }
            return outer + qualified(column, "catalog", "db", "table") + (column.flag("join_mark") ? "(+)" : "");
        }
        if (node instanceof Table table) {
            StringBuilder out = new StringBuilder(table.flag("only") ? "ONLY " : "")
                    .append(qualified(table, "catalog", "db"))
                    .append(sourceTail(table))
                    .append(tableAlias(table.node("alias")))
                    .append(table.flag("final") ? " FINAL" : "")
                    .append(sourceHints(table))
                    .append(pivots(table))
                    .append(inlineJoins(table));
            return out.toString();
        }
        if (node instanceof Select select) {
            return select(select);
        }
        if (node instanceof SetOperation setOperation) {
            return setOperation(setOperation);
        }
        if (node instanceof Subquery subquery) {
            StringBuilder out = new StringBuilder("(").append(sql(subquery.node("this"))).append(')')
                    .append(sourceTail(subquery))
                    .append(tableAlias(subquery.node("alias")))
                    .append(sourceHints(subquery))
                    .append(pivots(subquery))
                    .append(inlineJoins(subquery));
            return withPrefix(subquery) + queryTail(subquery, out);
        }
        if (node instanceof Paren paren) {
            return "(" + sql(paren.node("this")) + ")";
        }
        if (node instanceof Tuple tuple) {
            return "(" + list(tuple.list("expressions")) + ")";
        }
        if (node instanceof Alias aliased) {
            List<Expression> columns = aliased.list("columns");
            return sql(aliased.node("this")) + (dialect.supportsAsForColumnAlias() ? " AS " : " ")
                    + (columns.isEmpty() ? sql(aliased.node("alias")) : "(" + list(columns) + ")");
        }
        if (node instanceof Distinct distinct) {
            return "DISTINCT " + list(distinct.list("expressions"));
        }
        return clauseOrOperator(node);
    }

    private String clauseOrOperator(Expression node) {
        if (node instanceof Case caseExpression) {
            return caseExpression(caseExpression);
        }
        if (node instanceof Cast cast) {
            return cast.node("to") instanceof CharacterSet charset
                    ? "CONVERT(" + sql(cast.node("this")) + " USING " + sql(charset) + ")"
                    : "CAST(" + sql(cast.node("this")) + " AS " + sql(cast.node("to")) + ")";
        }
        if (node instanceof Bracket bracket) {
            return sql(bracket.node("this")) + "[" + list(bracket.list("expressions")) + "]";
        }
        if (node instanceof Prior prior) {
            return "PRIOR " + sql(prior.node("this"));
        }
        if (node instanceof ConnectByRoot root) {
            return "CONNECT_BY_ROOT " + sql(root.node("this"));
        }
        if (node instanceof Top top) {
            return "TOP " + sql(top.node("this"))
                    + (top.flag("percent") ? " PERCENT" : "")
                    + (top.flag("withTies") ? " WITH TIES" : "")
                    + (top.node("start") != null ? " START AT " + sql(top.node("start")) : "");
        }
        if (node instanceof Hint hint) {
            if (hint.string("raw") != null) {
                return hint.string("raw");
            }
            // 힌트 안의 인자는 쉼표가 아니라 공백으로 이어진다 — `INDEX(t idx_t_id)`.
            // 함수 표현을 그대로 쓰면 쉼표가 끼고, 그것을 안 받는 배포가 있다.
            StringBuilder out = new StringBuilder("/*+");
            for (Expression item : hint.list("expressions")) {
                out.append(' ');
                if (item instanceof Anonymous call) {
                    out.append(call.string("this")).append('(');
                    List<Expression> arguments = call.list("expressions");
                    for (int at = 0; at < arguments.size(); at++) {
                        out.append(at == 0 ? "" : " ").append(sql(arguments.get(at)));
                    }
                    out.append(')');
                } else {
                    out.append(sql(item));
                }
            }
            return out.append(" */").toString();
        }
        if (node instanceof Lock lock) {
            List<Expression> of = lock.list("expressions");
            return "FOR " + lock.string("this")
                    + (of.isEmpty() ? "" : " OF " + list(of))
                    + (lock.flag("skipLocked") ? " SKIP LOCKED" : "")
                    + (lock.arg("wait") != null && !lock.flag("wait") ? " NOWAIT" : "");
        }
        if (node instanceof WithTableHint hint) {
            return "WITH (" + list(hint.list("expressions")) + ")";
        }
        if (node instanceof IndexTableHint hint) {
            return hint.string("this") + " INDEX (" + list(hint.list("expressions")) + ")";
        }
        if (node instanceof BareTableHint hint) {
            return hint.string("this")
                    + (hint.node("expression") == null ? "" : " " + sql(hint.node("expression")));
        }
        if (node instanceof ParenTableHint hint) {
            return "(" + (hint.flag("keyword") ? "INDEX " : "") + sql(hint.node("this"))
                    + (hint.node("prefetch") == null ? "" : " PREFETCH " + sql(hint.node("prefetch")))
                    + (hint.string("cache") == null ? "" : " " + hint.string("cache")) + ")";
        }
        if (node instanceof TableSample sample) {
            String size = sql(sample.node("percent"))
                    + (sample.node("unit") == null ? "" : " " + sql(sample.node("unit")));
            return sample.string("keyword")
                    + (sample.node("method") == null ? "" : " " + sql(sample.node("method")))
                    + " " + (sample.flag("paren") ? "(" + size + ")" : size);
        }
        if (node instanceof Lambda lambda) {
            List<Expression> parameters = lambda.list("expressions");
            String head = parameters.size() == 1 ? sql(parameters.get(0)) : "(" + list(parameters) + ")";
            return head + " -> " + sql(lambda.node("this"));
        }
        if (node instanceof Kwarg named) {
            return sql(named.left()) + " => " + sql(named.right());
        }
        if (node instanceof Dot dot) {
            return sql(dot.left()) + (dot.flag("colon") ? ":" : ".") + sql(dot.right());
        }
        if (node instanceof Slice slice) {
            return sql(slice.left()) + ":" + sql(slice.right());
        }
        if (node instanceof Array array) {
            return (array.flag("bare") ? "" : "ARRAY") + "[" + list(array.list("expressions")) + "]";
        }
        if (node instanceof AtTimeZone atTimeZone) {
            return sql(atTimeZone.node("this")) + " AT TIME ZONE " + sql(atTimeZone.node("zone"));
        }
        if (node instanceof National national) {
            return "N" + dialect.stringLiteral(national.string("this"));
        }
        if (node instanceof Parameter parameter) {
            return "@" + sql(parameter.node("this"));
        }
        if (node instanceof CharacterSet charset) {
            return sql(charset.node("this"));
        }
        if (node instanceof Multiset multiset) {
            return "MULTISET(" + sql(multiset.node("this")) + ")";
        }
        if (node instanceof Keep keep) {
            return sql(keep.node("this")) + " KEEP (" + sql(keep.node("rank"))
                    + (keep.arg("first") == null ? "" : keep.flag("first") ? " FIRST" : " LAST")
                    + " " + sql(keep.node("order")) + ")";
        }
        if (node instanceof WithinGroup within) {
            return sql(within.node("this")) + " WITHIN GROUP (" + sql(within.node("expression")) + ")";
        }
        if (node instanceof Filter filter) {
            return sql(filter.node("this")) + " FILTER (" + sql(filter.node("expression")) + ")";
        }
        if (node instanceof IgnoreNulls treated) {
            return sql(treated.node("this")) + " IGNORE NULLS";
        }
        if (node instanceof RespectNulls treated) {
            return sql(treated.node("this")) + " RESPECT NULLS";
        }
        if (node instanceof DataType type) {
            List<Expression> parameters = type.list("expressions");
            String name = (type.string("name") == null ? "" : type.string("name") + " ")
                    + dialect.typeName(type.string("this"));
            if (parameters.isEmpty()) {
                return name;
            }
            // 안쪽이 타입이면 꺾쇠, 길이면 괄호다 — `ARRAY<INT64>` 대 `VARCHAR(10)`.
            boolean generic = parameters.get(0) instanceof DataType;
            return name + (generic ? "<" + list(parameters) + ">" : "(" + list(parameters) + ")");
        }
        if (node instanceof Struct struct) {
            return struct.flag("brace")
                    ? "{" + list(struct.list("expressions")) + "}"
                    : "STRUCT(" + list(struct.list("expressions")) + ")";
        }
        if (node instanceof PropertyEQ property) {
            return sql(property.left()) + ": " + sql(property.right());
        }
        if (node instanceof DataTypeParam parameter) {
            return sql(parameter.node("this"));
        }
        if (node instanceof Interval interval) {
            Var unit = (Var) interval.node("unit");
            // Db2 labeled duration 은 INTERVAL 없이 단위만 뒤에 붙는다 — 붙여 내면 Db2 가 못 읽는다.
            if (interval.flag("labeled")) {
                return sql(interval.node("this")) + " " + unit.string("this");
            }
            return "INTERVAL " + sql(interval.node("this")) + (unit == null ? "" : " " + unit.string("this"));
        }
        if (node instanceof Var var) {
            return var.string("this");
        }
        if (node instanceof Not negated) {
            Expression inner = negated.node("this");
            // 파서가 `x IS NOT y` 와 `x NOT IN (…)` 을 Not 으로 감싸 두었다. 되돌릴 때 접두
            // NOT 으로 내보내면 문법은 맞아도 원문과 달라진다.
            if (inner instanceof Is is) {
                return sql(is.left()) + " IS NOT " + sql(is.right());
            }
            if (inner instanceof In in) {
                return sql(in.node("this")) + (in.flag("global") ? " GLOBAL" : "") + " NOT IN " + inOperand(in);
            }
            if (inner instanceof Like like) {
                return sql(like.left()) + " NOT LIKE " + sql(like.right()) + escape(like);
            }
            if (inner instanceof ILike iLike) {
                return sql(iLike.left()) + " NOT ILIKE " + sql(iLike.right()) + escape(iLike);
            }
            if (inner instanceof Between between) {
                return sql(between.node("this")) + " NOT BETWEEN " + sql(between.node("low"))
                        + " AND " + sql(between.node("high"));
            }
            // `!~` 는 접두 부정이고 `NOT REGEXP` 는 중위 부정이다 — 접으면 원문이 달라진다.
            if (inner instanceof RegexpLike || inner instanceof RegexpILike) {
                Binary matcher = (Binary) inner;
                String spelling = matcher.string("op");
                return spelling.startsWith("~")
                        ? sql(matcher.left()) + " !" + spelling + " " + sql(matcher.right())
                        : sql(matcher.left()) + " NOT " + spelling + " " + sql(matcher.right());
            }
            return "NOT " + sql(inner);
        }
        if (node instanceof Neg negated) {
            String operand = sql(negated.node("this"));
            // `- -5` 를 붙여 쓰면 `--5` 가 되고 그 줄의 나머지가 주석이 된다.
            return operand.startsWith("-") ? "- " + operand : "-" + operand;
        }
        if (node instanceof Exists exists) {
            // 상류와 같이 공백을 두지 않는다 — EXISTS(SELECT 1).
            return "EXISTS(" + sql(exists.node("this")) + ")";
        }
        if (node instanceof Any any) {
            return "ANY " + sql(any.node("this"));
        }
        if (node instanceof All all) {
            return "ALL " + sql(all.node("this"));
        }
        if (node instanceof In in) {
            return sql(in.node("this")) + (in.flag("global") ? " GLOBAL" : "") + " IN " + inOperand(in);
        }
        if (node instanceof Between between) {
            return sql(between.node("this")) + " BETWEEN " + sql(between.node("low"))
                    + " AND " + sql(between.node("high"));
        }
        if (node instanceof Window window) {
            return window(window);
        }
        if (node instanceof WindowSpec spec) {
            return windowSpec(spec);
        }
        if (node instanceof Binary binary) {
            // 파서가 원문 철자를 실어 둔 연산자는 그대로 낸다 — 같은 뜻을 방언마다 다른
            // 글자로 쓰는 것들이라 표로 접으면 재생성이 그 방언에서 못 도는 SQL 을 만든다.
            String spelled = binary.string("op");
            if (spelled != null) {
                return sql(binary.left()) + " " + spelled + " " + sql(binary.right());
            }
            String operator = BINARY_OPERATORS.get(binary.kind());
            if (operator == null) {
                throw new UnsupportedOperationException("생성되지 않는 이항 연산자: " + binary.kind());
            }
            return sql(binary.left()) + " " + operator + " " + sql(binary.right()) + escape(binary);
        }
        if (node instanceof Func function) {
            return function(function);
        }
        return structural(node);
    }

    private String structural(Expression node) {
        if (node instanceof From from) {
            return "FROM " + sql(from.node("this"));
        }
        if (node instanceof Where where) {
            return "WHERE " + sql(where.node("this"));
        }
        if (node instanceof Having having) {
            return "HAVING " + sql(having.node("this"));
        }
        if (node instanceof Qualify qualify) {
            return "QUALIFY " + sql(qualify.node("this"));
        }
        if (node instanceof Group group) {
            return "GROUP BY " + (group.flag("all") ? "ALL" : groupKeys(group))
                    + (group.flag("totals") ? " WITH TOTALS" : "");
        }
        if (node instanceof Rollup rollup) {
            // MySQL 은 축을 적지 않는다 — `GROUP BY a WITH ROLLUP`. 괄호를 내면 문법이 깨진다.
            return rollup.list("expressions").isEmpty()
                    ? "WITH ROLLUP" : "ROLLUP (" + list(rollup.list("expressions")) + ")";
        }
        if (node instanceof Cube cube) {
            return "CUBE (" + list(cube.list("expressions")) + ")";
        }
        if (node instanceof GroupingSets sets) {
            return "GROUPING SETS (" + list(sets.list("expressions")) + ")";
        }
        if (node instanceof Order order) {
            return "ORDER " + (order.flag("siblings") ? "SIBLINGS " : "")
                    + "BY " + (order.flag("all") ? "ALL" : list(order.list("expressions")));
        }
        if (node instanceof Ordered ordered) {
            // 없는 것과 false 인 것은 다르다 — 없으면 원문이 방향을 말하지 않은 것이다.
            String direction = ordered.arg("desc") == null ? ""
                    : (ordered.flag("desc") ? " DESC" : " ASC");
            String nulls = ordered.arg("nulls_first") == null ? ""
                    : (ordered.flag("nulls_first") ? " NULLS FIRST" : " NULLS LAST");
            return sql(ordered.node("this")) + direction + nulls;
        }
        if (node instanceof Limit limit) {
            List<Expression> by = limit.list("by");
            return "LIMIT " + sql(limit.node("expression"))
                    + (by.isEmpty() ? "" : " BY " + list(by));
        }
        if (node instanceof Offset offset) {
            return "OFFSET " + sql(offset.node("expression"));
        }
        if (node instanceof Fetch fetch) {
            return fetch(fetch);
        }
        if (node instanceof Compute compute) {
            List<Expression> by = compute.list("by");
            return "COMPUTE " + list(compute.list("expressions")) + (by.isEmpty() ? "" : " BY " + list(by));
        }
        if (node instanceof Connect connect) {
            return connect(connect);
        }
        if (node instanceof Values values) {
            return "VALUES " + list(values.list("expressions"));
        }
        if (node instanceof Lateral lateral) {
            return lateral(lateral);
        }
        if (node instanceof Pivot pivot) {
            return pivot(pivot);
        }
        if (node instanceof PivotAlias aliased) {
            return sql(aliased.node("this")) + " AS " + sql(aliased.node("alias"));
        }
        if (node instanceof With with) {
            return "WITH " + (with.flag("recursive") ? "RECURSIVE " : "") + list(with.list("expressions"));
        }
        if (node instanceof CTE cte) {
            return sql(cte.node("alias")) + " AS (" + sql(cte.node("this")) + ")";
        }
        if (node instanceof TableAlias tableAlias) {
            List<Expression> columns = tableAlias.list("columns");
            return sql(tableAlias.node("this"))
                    + (columns.isEmpty() ? "" : "(" + list(columns) + ")");
        }
        if (node instanceof Join join) {
            return join(join);
        }
        String write = writeStatement(node);
        if (write != null) {
            Expression unread = node.node("unread");
            return unread == null ? write : write + " " + sql(unread);
        }
        throw new UnsupportedOperationException("생성되지 않는 node: " + node.kind());
    }

    // ── 쓰기·정의·권한 문장 ───────────────────────────────────────────

    /** @return 쓰기·정의·권한 node 가 아니면 null */
    private String writeStatement(Expression node) {
        if (node instanceof Command command) {
            return command.string("this")
                    + (command.string("expression") == null ? "" : " " + command.string("expression"));
        }
        if (node instanceof Insert insert) {
            return withPrefix(insert) + insert(insert);
        }
        if (node instanceof Update update) {
            return withPrefix(update) + update(update);
        }
        if (node instanceof Delete delete) {
            return withPrefix(delete) + delete(delete);
        }
        if (node instanceof Merge merge) {
            StringBuilder out = new StringBuilder("MERGE").append(optional(merge.node("hint")))
                    .append(merge.flag("into") ? " INTO " : " ").append(sql(merge.node("this")))
                    .append(" USING ").append(sql(merge.node("using")))
                    .append(" ON ").append(sql(merge.node("on")));
            for (Expression when : merge.list("expressions")) {
                out.append(' ').append(sql(when));
            }
            return withPrefix(merge) + out;
        }
        if (node instanceof When when) {
            return "WHEN " + (when.flag("matched") ? "" : "NOT ") + "MATCHED"
                    + (when.string("source") == null ? "" : " BY " + when.string("source"))
                    + (when.node("condition") == null ? "" : " AND " + sql(when.node("condition")))
                    + " THEN " + sql(when.node("then"));
        }
        if (node instanceof OnConflict conflict) {
            return onConflict(conflict);
        }
        if (node instanceof TruncateTable truncate) {
            return "TRUNCATE" + (truncate.flag("table") ? " TABLE" : "") + (truncate.flag("exists") ? " IF EXISTS" : "")
                    + " " + list(truncate.list("expressions")) + optional(truncate.node("options"));
        }
        if (node instanceof Drop drop) {
            return "DROP " + drop.string("kind") + (drop.flag("exists") ? " IF EXISTS" : "")
                    + " " + objects(drop.list("expressions"))
                    + (drop.node("on") == null ? "" : " ON " + sql(drop.node("on")))
                    + optional(drop.node("options"));
        }
        if (node instanceof Create create) {
            return create(create);
        }
        if (node instanceof Alter alter) {
            List<Expression> actions = alter.list("actions");
            return "ALTER " + alter.string("kind") + (alter.flag("exists") ? " IF EXISTS" : "")
                    + " " + sql(alter.node("this")) + (actions.isEmpty() ? "" : " " + list(actions));
        }
        if (node instanceof Grant || node instanceof Revoke) {
            return grant(node);
        }
        if (node instanceof ColumnDef column) {
            return sql(column.node("this"))
                    + (column.string("constraints") == null ? "" : " " + column.string("constraints"));
        }
        if (node instanceof Constraint constraint) {
            return constraint.string("this");
        }
        return null;
    }

    private String insert(Insert insert) {
        StringBuilder out = new StringBuilder(insert.string("verb") == null ? "INSERT" : insert.string("verb"))
                .append(optional(insert.node("hint")));
        if (insert.string("alternative") != null) {
            out.append(" OR ").append(insert.string("alternative"));
        }
        for (Expression modifier : insert.list("modifiers")) {
            out.append(' ').append(sql(modifier));
        }
        out.append(insert.flag("overwrite") ? " OVERWRITE" : "")
                .append(insert.flag("into") ? " INTO" : "")
                .append(insert.flag("table") ? " TABLE" : "");
        Expression target = insert.node("this");
        if (target != null) {
            out.append(' ').append(qualified(target, "catalog", "db"));
            if (target.node("alias") != null) {
                out.append(" AS ").append(sql(target.node("alias")));
            }
        }
        if (!insert.list("columns").isEmpty()) {
            out.append(" (").append(list(insert.list("columns"))).append(')');
        }
        out.append(output(insert));
        if (insert.flag("star")) {
            out.append(" *");
        }
        if (insert.flag("defaultValues")) {
            out.append(" DEFAULT VALUES");
        }
        if (!insert.list("expressions").isEmpty()) {
            out.append(" SET ").append(list(insert.list("expressions")));
        }
        out.append(optional(insert.node("expression")))
                .append(optional(insert.node("conflict")))
                .append(optional(insert.node("where")));
        return out.append(returning(insert)).toString();
    }

    private String update(Update update) {
        StringBuilder out = new StringBuilder("UPDATE").append(optional(update.node("hint")));
        if (update.string("alternative") != null) {
            out.append(" OR ").append(update.string("alternative"));
        }
        for (Expression modifier : update.list("modifiers")) {
            out.append(' ').append(sql(modifier));
        }
        out.append(optional(update.node("top")))
                .append(optional(update.node("this")))
                .append(" SET ").append(update.flag("star") ? "*" : list(update.list("expressions")))
                .append(output(update))
                .append(optional(update.node("from")))
                .append(optional(update.node("where")));
        if (update.node("deleteWhere") != null) {
            out.append(" DELETE ").append(sql(update.node("deleteWhere")));
        }
        return queryTail(update, out) + returning(update);
    }

    private String delete(Delete delete) {
        StringBuilder out = new StringBuilder("DELETE").append(optional(delete.node("hint")));
        for (Expression modifier : delete.list("modifiers")) {
            out.append(' ').append(sql(modifier));
        }
        out.append(optional(delete.node("top")));
        if (!delete.list("tables").isEmpty()) {
            out.append(' ').append(list(delete.list("tables")));
        }
        out.append(delete.flag("from") ? " FROM" : "").append(optional(delete.node("this"))).append(output(delete));
        if (delete.node("using") != null) {
            out.append(' ').append(delete.string("usingKeyword")).append(' ').append(sql(delete.node("using")));
        }
        out.append(optional(delete.node("where")));
        return queryTail(delete, out) + returning(delete);
    }

    private String onConflict(OnConflict conflict) {
        if (conflict.flag("duplicate")) {
            return "ON DUPLICATE KEY UPDATE " + list(conflict.list("expressions"));
        }
        StringBuilder out = new StringBuilder("ON CONFLICT");
        if (!conflict.list("keys").isEmpty()) {
            out.append(" (").append(list(conflict.list("keys"))).append(')');
        }
        if (conflict.node("keysWhere") != null) {
            out.append(" WHERE ").append(sql(conflict.node("keysWhere")));
        }
        if (conflict.node("constraint") != null) {
            out.append(" ON CONSTRAINT ").append(sql(conflict.node("constraint")));
        }
        if (conflict.flag("nothing")) {
            return out.append(" DO NOTHING").toString();
        }
        return out.append(" DO UPDATE SET ").append(list(conflict.list("expressions")))
                .append(optional(conflict.node("where"))).toString();
    }

    private String create(Create create) {
        StringBuilder out = new StringBuilder("CREATE");
        if (create.string("replace") != null) {
            out.append(" OR ").append(create.string("replace"));
        }
        out.append(' ').append(create.string("kind"))
                .append(create.flag("concurrently") ? " CONCURRENTLY" : "")
                .append(create.flag("exists") ? " IF NOT EXISTS" : "");
        if (create.node("this") != null) {
            out.append(' ').append(objects(List.of(create.node("this"))));
        }
        if (create.node("on") != null) {
            out.append(" ON ").append(sql(create.node("on")));
        }
        if (create.node("like") != null) {
            out.append(" LIKE ").append(sql(create.node("like")));
        }
        if (!create.list("schema").isEmpty()) {
            out.append(" (").append(list(create.list("schema"))).append(')');
        }
        if (!create.list("columns").isEmpty()) {
            out.append(" (").append(list(create.list("columns"))).append(')');
        }
        if (create.node("partitionOf") != null) {
            out.append(" PARTITION OF ").append(sql(create.node("partitionOf")));
        }
        if (create.node("clone") != null) {
            out.append(" CLONE ").append(sql(create.node("clone")));
        }
        if (create.node("for") != null) {
            out.append(" FOR ").append(sql(create.node("for")));
        }
        out.append(optional(create.node("options")));
        if (create.node("expression") != null) {
            out.append(" AS ").append(sql(create.node("expression")));
        }
        return out.append(optional(create.node("tail"))).toString();
    }

    private String grant(Expression node) {
        boolean revoke = node instanceof Revoke;
        StringBuilder out = new StringBuilder(revoke ? "REVOKE" : "GRANT");
        if (node.string("optionFor") != null) {
            out.append(' ').append(node.string("optionFor")).append(" OPTION FOR");
        }
        out.append(' ').append(list(node.list("privileges")));
        if (!node.list("securables").isEmpty()) {
            out.append(" ON");
            if (node.string("kind") != null) {
                out.append(' ').append(node.string("kind"));
            }
            out.append(node.flag("scoped") ? "::" : " ").append(objects(node.list("securables")));
        }
        out.append(revoke ? " FROM " : " TO ").append(list(node.list("principals")));
        return out.append(optional(node.node("options"))).toString();
    }

    /** 이름 뒤에 인자 목록({@code signature})이 붙는 객체 이름들 — {@code DROP FUNCTION f(int)}. */
    private String objects(List<Expression> names) {
        List<String> parts = new ArrayList<>();
        for (Expression name : names) {
            String signature = name.string("signature");
            parts.add(sql(name) + (signature == null ? "" : "(" + signature + ")"));
        }
        return String.join(", ", parts);
    }

    private String output(Expression node) {
        List<Expression> items = node.list("output");
        if (items.isEmpty()) {
            return "";
        }
        List<Expression> columns = node.list("outputColumns");
        return " OUTPUT " + list(items)
                + (node.node("outputInto") == null ? "" : " INTO " + sql(node.node("outputInto")))
                + (columns.isEmpty() ? "" : " (" + list(columns) + ")");
    }

    private String returning(Expression node) {
        List<Expression> items = node.list("returning");
        return items.isEmpty() ? "" : " RETURNING " + list(items);
    }

    private String optional(Expression node) {
        return node == null ? "" : " " + sql(node);
    }

    // ── 조립 ──────────────────────────────────────────────────────────

    private String select(Select select) {
        StringBuilder out = new StringBuilder("SELECT");
        if (select.node("hint") != null) {
            out.append(' ').append(sql(select.node("hint")));
        }
        for (Expression modifier : select.list("modifiers")) {
            out.append(' ').append(sql(modifier));
        }
        Expression distinct = select.node("distinct");
        if (distinct != null) {
            out.append(" DISTINCT");
            List<Expression> on = distinct.list("on");
            if (!on.isEmpty()) {
                out.append(" ON (").append(list(on)).append(')');
            }
        }
        // TOP 은 projection <b>앞</b>이다 — LIMIT 처럼 뒤에 붙이면 문법이 성립하지 않는다.
        if (select.node("top") != null) {
            out.append(' ').append(sql(select.node("top")));
        }
        out.append(' ').append(list(select.projections()));
        appendClause(out, select.node("from"));
        for (Expression join : select.joins()) {
            // 쉼표 조인은 키워드가 없다 — 원문에 없던 JOIN 을 만들지 않는다.
            out.append(isCommaJoin((Join) join) ? ", " : " ").append(sql(join));
        }
        if (select.node("prewhere") != null) {
            out.append(" PREWHERE ").append(sql(select.node("prewhere").node("this")));
        }
        appendClause(out, select.node("where"));
        if (select.node("withFilter") != null) {
            out.append(" WITH ").append(sql(select.node("withFilter")));
        }
        appendClause(out, select.node("group"));
        appendClause(out, select.node("having"));
        appendClause(out, select.node("connect"));
        appendClause(out, select.node("qualify"));
        for (String clause : List.of("distribute", "cluster", "sort")) {
            Expression items = select.node(clause);
            if (items != null) {
                out.append(' ').append(items.string("kind")).append(" BY ")
                        .append(list(items.list("expressions")));
            }
        }
        // ORDER BY 이후는 queryTail 이 붙인다 — 여기서도 붙이면 두 번 나온다.
        return withPrefix(select) + queryTail(select, out);
    }

    /**
     * ORDER BY·LIMIT·OFFSET 은 SELECT 뿐 아니라 집합 연산과 괄호 친 질의에도 붙는다. 한 곳에
     * 두는 이유는 <b>빠뜨리면 절이 조용히 사라지기 때문</b>이다 — 문법은 여전히 맞고 결과만 다르다.
     */
    private String queryTail(Expression query, StringBuilder out) {
        appendClause(out, query.node("order"));
        // LIMIT n BY c 에 오프셋이 붙으면 `LIMIT 오프셋, 개수 BY c` 한 절로 낸다. 따로 낸
        // `LIMIT n BY c OFFSET m` 은 ClickHouse 가 문법 오류로 거절하고, `OFFSET` 을 BY 앞으로
        // 옮긴 형태는 서버는 받지만 우리 파서가 못 읽어 왕복이 깨진다.
        Expression limit = query.node("limit");
        Expression offset = query.node("offset");
        if (limit instanceof Limit limitBy && !limitBy.list("by").isEmpty() && offset != null) {
            out.append(" LIMIT ").append(sql(offset.node("expression")))
                    .append(", ").append(sql(limitBy.node("expression")))
                    .append(" BY ").append(list(limitBy.list("by")));
        } else {
            appendClause(out, limit);
            appendClause(out, offset);
        }
        appendClause(out, query.node("fetch"));
        // 아래 순서는 Sybase ASE 문법의 순서다 — COMPUTE · FOR UPDATE/READ ONLY · AT ISOLATION ·
        // FOR BROWSE · PLAN. 바꾸면 재생성본이 그 DB 에서 문법 오류가 된다. Db2 절(OPTIMIZE FOR ·
        // WITH UR)은 순서가 자유라 이 사이 어디든 된다.
        for (Expression compute : query.list("compute")) {
            out.append(' ').append(sql(compute));
        }
        for (Expression lock : query.list("locks")) {
            out.append(' ').append(sql(lock));
        }
        if (query.node("optimizeFor") != null) {
            out.append(" OPTIMIZE FOR ").append(sql(query.node("optimizeFor"))).append(" ROWS");
        }
        if (query.string("isolation") != null) {
            out.append(query.flag("isolationWith") ? " WITH " : " AT ISOLATION ").append(query.string("isolation"));
        }
        if (query.flag("browse")) {
            out.append(" FOR BROWSE");
        }
        if (query.node("plan") != null) {
            out.append(" PLAN ").append(sql(query.node("plan")));
        }
        // ClickHouse 는 SETTINGS·FORMAT 이 질의의 맨 끝이다 — 앞으로 옮기면 문법 오류가 된다.
        List<Expression> settings = query.list("settings");
        if (!settings.isEmpty()) {
            out.append(" SETTINGS ").append(list(settings));
        }
        if (query.node("format") != null) {
            out.append(" FORMAT ").append(query.node("format").string("this"));
        }
        return out.toString();
    }

    private String withPrefix(Expression query) {
        With with = (With) query.node("with");
        return with == null ? "" : sql(with) + " ";
    }

    private String inOperand(In in) {
        Expression query = in.node("query");
        return query != null ? sql(query) : "(" + list(in.list("expressions")) + ")";
    }

    private String inlineJoins(Expression source) {
        // 괄호로 묶은 조인은 안쪽 조인을 소스 자신이 든다 — 빼면 조인이 통째로 사라진다.
        StringBuilder out = new StringBuilder();
        for (Expression join : source.list("joins")) {
            out.append(isCommaJoin((Join) join) ? ", " : " ").append(sql(join));
        }
        return out.toString();
    }

    private static boolean isApplyOrLateralView(Join join) {
        return join.target() instanceof Lateral lateral
                && (lateral.arg("cross_apply") != null || lateral.flag("view"));
    }

    private static boolean isCommaJoin(Join join) {
        // ARRAY JOIN 도 side 말고는 다 없지만 쉼표 조인이 아니다 — 쉼표를 내면 크로스 조인이 된다.
        if (join.flag("array")) {
            return false;
        }
        // APPLY·LATERAL VIEW 는 side·kind·ON 이 다 없지만 쉼표 조인이 아니다.
        if (isApplyOrLateralView(join)) {
            return false;
        }
        return join.arg("side") == null && join.arg("kind") == null
                && join.on() == null && join.list("using").isEmpty();
    }

    private String join(Join join) {
        // ARRAY JOIN 은 조인 대상이 없다 — 쉼표 조인 판정보다 먼저 걸러야 target 이 null 로 샌다.
        if (join.flag("array")) {
            return (join.string("side") == null ? "" : join.string("side") + " ")
                    + "ARRAY JOIN " + list(join.list("expressions"));
        }
        if (isCommaJoin(join)) {
            return sql(join.target());
        }
        // APPLY·LATERAL VIEW 는 제가 조인 키워드다 — 앞에 JOIN 을 더 내면 문법이 깨진다.
        if (isApplyOrLateralView(join)) {
            return sql(join.target());
        }
        StringBuilder out = new StringBuilder();
        String side = join.string("side");
        String kind = join.string("kind");
        // GLOBAL·ANY·ASOF 는 side 보다 앞이다 — `GLOBAL ANY LEFT JOIN`.
        if (join.string("modifier") != null) {
            out.append(join.string("modifier")).append(' ');
        }
        // 저장된 원문 철자 그대로. 대문자로 접으면 재생성이 원문을 바꾸고, 다시 파싱했을 때
        // args 가 달라져 트리마저 흔들린다.
        if (side != null) {
            out.append(side).append(' ');
        }
        if (kind != null) {
            out.append(kind).append(' ');
        }
        out.append("JOIN ").append(sql(join.target()));
        if (join.on() != null) {
            out.append(" ON ").append(sql(join.on()));
        }
        List<Expression> using = join.list("using");
        if (!using.isEmpty()) {
            out.append(" USING (").append(list(using)).append(')');
        }
        return out.toString();
    }

    private String fetch(Fetch fetch) {
        StringBuilder out = new StringBuilder("FETCH");
        String direction = fetch.string("direction");
        if (direction != null) {
            out.append(' ').append(direction);
        }
        if (fetch.node("count") != null) {
            out.append(' ').append(sql(fetch.node("count")));
        }
        if (fetch.flag("percent")) {
            out.append(" PERCENT");
        }
        out.append(" ROWS");
        if (fetch.flag("only")) {
            out.append(" ONLY");
        } else if (fetch.flag("withTies")) {
            out.append(" WITH TIES");
        }
        return out.toString();
    }

    private String connect(Connect connect) {
        StringBuilder out = new StringBuilder();
        if (connect.node("start") != null) {
            out.append("START WITH ").append(sql(connect.node("start"))).append(' ');
        }
        out.append("CONNECT BY ");
        if (connect.flag("nocycle")) {
            out.append("NOCYCLE ");
        }
        return out.append(sql(connect.node("this"))).toString();
    }

    private String lateral(Lateral lateral) {
        if (lateral.flag("view")) {
            List<Expression> columns = lateral.list("columns");
            return "LATERAL VIEW " + (lateral.flag("outer") ? "OUTER " : "")
                    + sql(lateral.node("this"))
                    + tableAlias(lateral.node("alias"))
                    + (columns.isEmpty() ? "" : " AS " + list(columns));
        }
        if (lateral.arg("cross_apply") != null) {
            return (lateral.flag("cross_apply") ? "CROSS APPLY " : "OUTER APPLY ")
                    + sql(lateral.node("this"));
        }
        return "LATERAL " + sql(lateral.node("this"));
    }

    private String pivot(Pivot pivot) {
        StringBuilder out = new StringBuilder(pivot.flag("unpivot") ? "UNPIVOT(" : "PIVOT(");
        out.append(list(pivot.list("expressions")));
        for (Expression field : pivot.list("fields")) {
            out.append(" FOR ").append(sql(field.node("this")));
            out.append(" IN (").append(list(field.list("expressions"))).append(")");
        }
        out.append(')');
        return out.append(tableAlias(pivot.node("alias"))).toString();
    }

    private String setOperation(SetOperation node) {
        String keyword;
        keyword = switch (node.kind()) {
            case "Union" -> "UNION";
            case "Intersect" -> "INTERSECT";
            case "Except" -> "EXCEPT";
            default -> throw new UnsupportedOperationException("생성되지 않는 집합 연산: " + node.kind());
        };
        // 원문이 MINUS 였으면 그대로 되돌린다 — EXCEPT 를 모르는 Oracle 배포가 있다.
        if (node.string("op") != null) {
            keyword = node.string("op");
        }
        StringBuilder out = new StringBuilder(sql(node.left()));
        out.append(' ').append(keyword);
        if (!node.flag("distinct")) {
            out.append(" ALL");
        }
        if (node.flag("byName")) {
            out.append(" BY NAME");
        }
        out.append(' ').append(sql(node.right()));
        return withPrefix(node) + queryTail(node, out);
    }

    private String caseExpression(Case node) {
        StringBuilder out = new StringBuilder("CASE");
        if (node.node("this") != null) {
            out.append(' ').append(sql(node.node("this")));
        }
        for (Expression branch : node.list("ifs")) {
            If condition = (If) branch;
            out.append(" WHEN ").append(sql(condition.node("this")))
                    .append(" THEN ").append(sql(condition.node("true")));
        }
        if (node.node("default") != null) {
            out.append(" ELSE ").append(sql(node.node("default")));
        }
        return out.append(" END").toString();
    }

    private String window(Window window) {
        StringBuilder out = new StringBuilder(sql(window.node("this"))).append(" OVER (");
        List<String> parts = new ArrayList<>();
        List<Expression> partitionBy = window.list("partition_by");
        if (!partitionBy.isEmpty()) {
            parts.add("PARTITION BY " + list(partitionBy));
        }
        if (window.node("order") != null) {
            parts.add(sql(window.node("order")));
        }
        if (window.node("spec") != null) {
            parts.add(sql(window.node("spec")));
        }
        return out.append(String.join(" ", parts)).append(')').toString();
    }

    private String windowSpec(WindowSpec spec) {
        // side·kind 와 같은 이유로 원문 철자 그대로.
        StringBuilder out = new StringBuilder(spec.string("kind"));
        boolean between = spec.arg("end") != null;
        if (between) {
            out.append(" BETWEEN");
        }
        out.append(' ').append(bound(spec.arg("start"), spec.string("start_side")));
        if (between) {
            out.append(" AND ").append(bound(spec.arg("end"), spec.string("end_side")));
        }
        return out.toString();
    }

    private String bound(Object value, String side) {
        String text = value instanceof Expression node ? sql(node) : String.valueOf(value);
        return side == null ? text : text + " " + side;
    }

    /**
     * 인자 뒤에 붙는 정렬·구분자·null 처리·개수 제한. 닫는 괄호 <b>안</b>이라 함수 표현 어디에
     * 붙든 자리가 같고, 값이라 버리면 결과 문자열의 순서·구분자가 달라진다.
     *
     * <p>{@code nulls} 는 괄호 안에 <b>쓰인</b> 것만 온다 — 괄호 밖은 {@code IgnoreNulls} 래퍼가
     * 진다. 읽은 자리에 되돌려야 방언이 받는 자리를 벗어나지 않는다.
     */
    private String argumentTail(Expression function) {
        return (function.node("order") == null ? "" : " " + sql(function.node("order")))
                + (function.node("separator") == null ? "" : " SEPARATOR " + sql(function.node("separator")))
                + (function.node("nulls") == null ? "" : " " + sql(function.node("nulls")) + " NULLS")
                + (function.node("limit") == null ? "" : " " + sql(function.node("limit")));
    }

    private String function(Func function) {
        if (function instanceof NiladicConstant constant) {
            // 괄호 없이 쓰는 상수 — 이름 그대로 낸다. SYSDATE 는 제 철자를 지키고, Db2 의 띄어 쓴
            // special register 도 그대로 띄어 낸다.
            if (constant.flag("sysdate")) {
                return "SYSDATE";
            }
            String name = SNAKE_NAMES.get(constant.kind());
            return constant.flag("spaced") ? name.replace('_', ' ') : name;
        }
        if (function instanceof Anonymous anonymous) {
            // ClickHouse 파라메트릭 집계 — 파라미터 괄호가 인자 괄호 <b>앞</b>이다.
            List<Expression> parameters = anonymous.list("parameters");
            String name = anonymous.flag("quoted")
                    ? quoted(anonymous.string("this")) : anonymous.string("this");
            return qualifierPrefix(anonymous)
                    + name
                    + (parameters.isEmpty() ? "" : "(" + list(parameters) + ")")
                    + "(" + list(anonymous.list("expressions"))
                    + argumentTail(anonymous) + ")";
        }
        if (function instanceof Extract extract) {
            return "EXTRACT(" + sql(extract.node("this")) + " FROM " + sql(extract.node("expression")) + ")";
        }
        if (function instanceof Substring substring) {
            return "SUBSTRING(" + sql(substring.node("this"))
                    + (substring.node("start") == null ? "" : ", " + sql(substring.node("start")))
                    + (substring.node("length") == null ? "" : ", " + sql(substring.node("length"))) + ")";
        }
        if (function instanceof TryCast cast) {
            return dialect.tryCastName() + "(" + sql(cast.node("this")) + " AS " + sql(cast.node("to")) + ")";
        }
        if (function instanceof Round round) {
            return "ROUND(" + sql(round.node("this"))
                    + (round.node("decimals") == null ? "" : ", " + sql(round.node("decimals"))) + ")";
        }
        if (function instanceof If condition) {
            return "IF(" + sql(condition.node("this")) + ", " + sql(condition.node("true"))
                    + (condition.node("false") == null ? "" : ", " + sql(condition.node("false"))) + ")";
        }
        List<String> arguments = new ArrayList<>();
        if (function.node("this") != null) {
            arguments.add(sql(function.node("this")));
        }
        for (Expression rest : function.list("expressions")) {
            arguments.add(sql(rest));
        }
        return FunctionCatalog.nameOf(function) + "(" + String.join(", ", arguments)
                + argumentTail(function) + ")";
    }

    // ── 낱개 ──────────────────────────────────────────────────────────

    private String groupKeys(Group group) {
        List<String> parts = new ArrayList<>();
        for (Expression key : group.list("expressions")) {
            parts.add(sql(key));
        }
        StringBuilder tail = new StringBuilder();
        for (Expression key : group.list("rollup")) {
            // 축을 적지 않는 MySQL 형태는 키 목록이 아니라 뒤에 붙는 꼬리다.
            if (key.list("expressions").isEmpty()) {
                tail.append(' ').append(sql(key));
            } else {
                parts.add(sql(key));
            }
        }
        for (Expression key : group.list("cube")) {
            parts.add(sql(key));
        }
        for (Expression key : group.list("grouping_sets")) {
            parts.add(sql(key));
        }
        return String.join(", ", parts) + tail;
    }

    /** {@code UNNEST(x) WITH ORDINALITY} — 별칭보다 앞에 온다. */
    private String sourceTail(Expression source) {
        if (source.flag("offset")) {
            return " WITH OFFSET"
                    + (source.node("offsetAlias") == null ? "" : " AS " + sql(source.node("offsetAlias")));
        }
        return source.flag("ordinality") ? " WITH ORDINALITY" : "";
    }

    /**
     * 잠금·인덱스·표본 지시. 빠뜨리면 <b>조용히</b> 사라지고, 별칭 <b>앞</b>에 내면 그 방언에서
     * 문법 오류가 된다 — tsql 은 {@code t AS a WITH (NOLOCK)}, mysql 은 {@code t a USE INDEX (i)},
     * postgres 는 {@code t AS a TABLESAMPLE …} 로 셋 다 별칭 뒤다.
     */
    private String sourceHints(Expression source) {
        StringBuilder out = new StringBuilder();
        for (Expression hint : source.list("hints")) {
            out.append(' ').append(sql(hint));
        }
        if (source.node("sample") != null) {
            out.append(' ').append(sql(source.node("sample")));
        }
        return out.toString();
    }

    private String pivots(Expression source) {
        StringBuilder out = new StringBuilder();
        for (Expression pivot : source.list("pivots")) {
            out.append(' ').append(sql(pivot));
        }
        return out.toString();
    }

    /** 한정된 함수 호출의 {@code schema.} 접두. 이름이 문자열이라 {@link #qualified} 를 못 쓴다. */
    private String qualifierPrefix(Expression node) {
        Expression db = node.node("db");
        if (db == null) {
            return "";
        }
        Expression catalog = node.node("catalog");
        return (catalog == null ? "" : sql(catalog) + ".") + sql(db) + ".";
    }

    /** {@code catalog.db.this} — 있는 조각만, 안쪽이 마지막. */
    private String qualified(Expression node, String... outerKeys) {
        StringBuilder out = new StringBuilder();
        for (String key : outerKeys) {
            Expression part = node.node(key);
            if (part != null) {
                out.append(sql(part)).append('.');
            }
        }
        return out.append(sql(node.node("this"))).toString();
    }

    /** {@code LIKE} 계열의 {@code ESCAPE '…'}. 다른 이항 연산자에는 이 키가 없어 빈 문자열이다. */
    private String escape(Expression like) {
        return like.node("escape") == null ? "" : " ESCAPE " + sql(like.node("escape"));
    }

    private String alias(Expression alias) {
        return alias == null ? "" : " AS " + sql(alias);
    }

    /** 테이블 별칭은 방언에 따라 {@code AS} 를 못 쓴다 — 컬럼 별칭과 규칙이 다르다. */
    private String tableAlias(Expression alias) {
        if (alias == null) {
            return "";
        }
        return (dialect.supportsAsForTableAlias() ? " AS " : " ") + sql(alias);
    }

    private void appendClause(StringBuilder out, Expression clause) {
        if (clause != null) {
            out.append(' ').append(sql(clause));
        }
    }

    private String list(List<Expression> nodes) {
        return nodes.stream().map(this::sql).collect(Collectors.joining(", "));
    }

    protected Dialect dialect() {
        return dialect;
    }

    private static final Map<String, String> SNAKE_NAMES = Map.of(
            "CurrentDate", "CURRENT_DATE",
            "CurrentTimestamp", "CURRENT_TIMESTAMP",
            "CurrentTime", "CURRENT_TIME",
            "CurrentUser", "CURRENT_USER");

    private static final Map<String, String> BINARY_OPERATORS = Map.ofEntries(
            Map.entry("EQ", "="), Map.entry("NEQ", "<>"),
            Map.entry("GT", ">"), Map.entry("GTE", ">="),
            Map.entry("LT", "<"), Map.entry("LTE", "<="),
            Map.entry("Add", "+"), Map.entry("Sub", "-"),
            Map.entry("Mul", "*"), Map.entry("Div", "/"), Map.entry("Mod", "%"),
            Map.entry("And", "AND"), Map.entry("Or", "OR"),
            Map.entry("DPipe", "||"), Map.entry("Is", "IS"),
            Map.entry("Overlaps", "OVERLAPS"), Map.entry("Collate", "COLLATE"),
            Map.entry("IntDiv", "DIV"), Map.entry("Xor", "XOR"),
            Map.entry("Like", "LIKE"), Map.entry("ILike", "ILIKE"));
}
