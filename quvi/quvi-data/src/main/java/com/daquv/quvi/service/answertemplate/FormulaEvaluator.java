package com.daquv.quvi.service.answertemplate;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

/**
 * {@link Formula} → 값 하나. 값은 {@code BigInteger}/{@code BigDecimal}/{@code Double}/{@code String}/
 * {@code Boolean}/날짜·시각/{@code List} 중 하나이며, 표나 컬럼이 그대로 나가면 실패다 — 한 문장에
 * 실을 수 없기 때문이다.
 *
 * <p>이름 하나({@code df}·{@code Table1}·맨이름 컬럼)가 무엇을 가리키는지는 여기서만 정해진다.
 */
final class FormulaEvaluator {

    private final ResultTables tables;
    private final String language;

    /** @param language {@code str(목록)} 이 목록을 접는 문구의 언어 — {@link ValueText#text(Object, String)} */
    FormulaEvaluator(ResultTables tables, String language) {
        this.tables = tables;
        this.language = language;
    }

    // sealed interface 라 여기 빠진 갈래가 있으면 곧 평가 실패다 — 자바 17 은 switch 패턴 매칭이
    // preview 라 컴파일러가 빠짐을 잡아 주지 못한다. 갈래를 늘리면 이 사슬도 같이 늘려야 한다.
    Object evaluate(Formula formula) {
        if (formula instanceof Formula.Literal literal) {
            return literal.value();
        }
        if (formula instanceof Formula.Name name) {
            return resolve(name.id());
        }
        if (formula instanceof Formula.Column column) {
            return column(evaluate(column.owner()), column.key());
        }
        if (formula instanceof Formula.Element element) {
            return element(evaluate(element.source()), value(element.index()));
        }
        if (formula instanceof Formula.Aggregate aggregate) {
            return aggregate(aggregate);
        }
        if (formula instanceof Formula.Call call) {
            return builtin(call.name(), arguments(call));
        }
        if (formula instanceof Formula.Binary binary) {
            return binary(binary);
        }
        if (formula instanceof Formula.Negate negate) {
            return ValueArithmetic.negate(value(negate.operand()));
        }
        if (formula instanceof Formula.Not not) {
            return !truthy(value(not.operand()));
        }
        if (formula instanceof Formula.Comparison comparison) {
            return comparison(comparison);
        }
        if (formula instanceof Formula.Logical logical) {
            return logical(logical);
        }
        Formula.Conditional conditional = (Formula.Conditional) formula;
        return truthy(value(conditional.test()))
                ? evaluate(conditional.whenTrue()) : evaluate(conditional.whenFalse());
    }

    private Object value(Formula formula) {
        return single(evaluate(formula));
    }

    /**
     * 행이 하나뿐인 표의 컬럼은 그 행의 값이다 — 가리킬 수 있는 값이 하나라 고를 것이 없다. 집계 SQL 의 결과가 늘 이 모양이라
     * 모델은 {@code table1['total']} 로 쓴다. 행이 둘 이상이면 어느 행인지 말하지 않은 것이라 그대로 둔다(뒤에서 거절된다).
     */
    static Object single(Object value) {
        return value instanceof ColumnVector column && column.size() == 1 ? column.at(0) : value;
    }

    private Object resolve(String id) {
        if ("df".equals(id)) {
            return tables;
        }
        ResultTable table = tables.table(id);
        if (table != null) {
            return table;
        }
        ColumnVector column = tables.bareColumn(id);
        if (column != null) {
            return column;
        }
        throw new TemplateEvalException(TemplateRule.UNKNOWN_NAME, "'" + id + "' is neither a table nor a column");
    }

    private Object column(Object owner, String key) {
        if (owner instanceof ResultTables set) {
            return set.column(key);
        }
        if (owner instanceof ResultTable table) {
            ColumnVector column = table.column(key);
            if (column == null) {
                throw new TemplateEvalException(TemplateRule.UNKNOWN_COLUMN,
                        "table '" + table.name() + "' has no column '" + key + "'");
            }
            return column;
        }
        throw new TemplateEvalException(TemplateRule.SYNTAX, "'" + key + "' cannot be looked up on this value");
    }

    private Object element(Object source, Object index) {
        int position = position(index);
        if (source instanceof ColumnVector column) {
            return column.at(position);
        }
        if (source instanceof List<?> items) {
            int resolved = position < 0 ? items.size() + position : position;
            if (resolved < 0 || resolved >= items.size()) {
                throw new TemplateEvalException(TemplateRule.POSITION_OUT_OF_RANGE,
                        "position " + position + " is outside the " + items.size() + " values");
            }
            return items.get(resolved);
        }
        throw new TemplateEvalException(TemplateRule.SYNTAX, "this value cannot be indexed by position");
    }

    private static int position(Object index) {
        Object number = ValueArithmetic.normalize(index);
        if (!ValueArithmetic.isIntegral(number)) {
            throw new TemplateEvalException(TemplateRule.POSITION_OUT_OF_RANGE,
                    "a position must be an integer: " + ValueText.text(index));
        }
        BigInteger exact = (BigInteger) number;
        if (exact.bitLength() > 31) {
            throw new TemplateEvalException(TemplateRule.POSITION_OUT_OF_RANGE,
                    "a position is too large: " + exact);
        }
        return exact.intValueExact();
    }

    private Object aggregate(Formula.Aggregate aggregate) {
        Object source = evaluate(aggregate.source());
        if (!(source instanceof ColumnVector column)) {
            throw new TemplateEvalException(TemplateRule.SYNTAX, "an aggregate applies to a column only");
        }
        return switch (aggregate.kind()) {
            case SUM -> column.sum();
            case MEAN -> column.mean();
            case COUNT -> column.count();
            case TO_LIST -> column.toList();
        };
    }

    private List<Object> arguments(Formula.Call call) {
        List<Object> values = new ArrayList<>(call.arguments().size());
        for (Formula argument : call.arguments()) {
            values.add(evaluate(argument));
        }
        return values;
    }

    private Object binary(Formula.Binary binary) {
        Object left = value(binary.left());
        Object right = value(binary.right());
        return switch (binary.operator()) {
            case ADD -> ValueArithmetic.add(left, right);
            case SUBTRACT -> ValueArithmetic.subtract(left, right);
            case MULTIPLY -> ValueArithmetic.multiply(left, right);
            case DIVIDE -> ValueArithmetic.divide(left, right);
            case FLOOR_DIVIDE -> ValueArithmetic.floorDivide(left, right);
            case MODULO -> ValueArithmetic.modulo(left, right);
            case POWER -> ValueArithmetic.power(left, right);
        };
    }

    private Object comparison(Formula.Comparison comparison) {
        Object left = value(comparison.operands().get(0));
        for (int i = 0; i < comparison.operators().size(); i++) {
            Object right = value(comparison.operands().get(i + 1));
            if (!holds(comparison.operators().get(i), left, right)) {
                return Boolean.FALSE;
            }
            left = right;
        }
        return Boolean.TRUE;
    }

    private static boolean holds(Formula.CompareOperator operator, Object left, Object right) {
        return switch (operator) {
            case EQUAL -> ValueArithmetic.equal(left, right);
            case NOT_EQUAL -> !ValueArithmetic.equal(left, right);
            case LESS -> ValueArithmetic.compare(left, right) < 0;
            case LESS_OR_EQUAL -> ValueArithmetic.compare(left, right) <= 0;
            case GREATER -> ValueArithmetic.compare(left, right) > 0;
            case GREATER_OR_EQUAL -> ValueArithmetic.compare(left, right) >= 0;
        };
    }

    // ── 내장 함수 ───────────────────────────────────────────────────────────
    //
    // 컬럼과 표를 값처럼 다루는 유일한 자리다 — len(df) 는 행 수, sum(컬럼) 은 합.
    // 여기 없는 이름은 파서가 이미 떨어뜨렸다.

    private Object builtin(String name, List<Object> arguments) {
        return switch (name) {
            case "len" -> length(single(name, arguments));
            case "abs" -> ValueArithmetic.absolute(single(single(name, arguments)));
            case "int" -> ValueArithmetic.toInteger(single(single(name, arguments)));
            case "float" -> ValueArithmetic.toDouble(single(single(name, arguments)));
            case "str" -> ValueText.text(single(single(name, arguments)), language);
            case "round" -> round(arguments);
            case "sum" -> total(arguments);
            case "sorted" -> sorted(single(name, arguments));
            case "min" -> extreme(arguments, true);
            case "max" -> extreme(arguments, false);
            default -> throw new TemplateEvalException(TemplateRule.SYNTAX, "unknown function: " + name);
        };
    }

    private static Object single(String name, List<Object> arguments) {
        if (arguments.size() != 1) {
            throw new TemplateEvalException(TemplateRule.SYNTAX, name + " takes exactly one argument");
        }
        return arguments.get(0);
    }

    private BigInteger length(Object value) {
        if (value instanceof ResultTables set) {
            return BigInteger.valueOf(set.single().rowCount());
        }
        if (value instanceof ResultTable table) {
            return BigInteger.valueOf(table.rowCount());
        }
        if (value instanceof ColumnVector column) {
            return BigInteger.valueOf(column.size());
        }
        if (value instanceof List<?> items) {
            return BigInteger.valueOf(items.size());
        }
        if (value instanceof String text) {
            return BigInteger.valueOf(text.length());
        }
        throw new TemplateEvalException(TemplateRule.SYNTAX, "this value has no length");
    }

    private static Object round(List<Object> arguments) {
        if (arguments.isEmpty() || arguments.size() > 2) {
            throw new TemplateEvalException(TemplateRule.SYNTAX, "round takes one or two arguments");
        }
        Integer digits = arguments.size() == 2 ? position(arguments.get(1)) : null;
        if (digits != null && Math.abs((long) digits) > ValueFormat.MAX_PRECISION) {
            throw new TemplateEvalException(TemplateRule.FORMAT_SPEC,
                    "round takes at most " + ValueFormat.MAX_PRECISION + " digits: " + digits);
        }
        return ValueArithmetic.round(single(arguments.get(0)), digits);
    }

    private static Object total(List<Object> arguments) {
        if (arguments.isEmpty() || arguments.size() > 2) {
            throw new TemplateEvalException(TemplateRule.SYNTAX, "sum takes one or two arguments");
        }
        if (arguments.size() == 1 && arguments.get(0) instanceof ColumnVector column) {
            return column.total();
        }
        Object accumulated = arguments.size() == 2 ? arguments.get(1) : BigInteger.ZERO;
        for (Object value : values(arguments.get(0))) {
            accumulated = ValueArithmetic.add(accumulated, value);
        }
        return accumulated;
    }

    private static List<Object> sorted(Object value) {
        List<Object> items = new ArrayList<>(values(value));
        items.sort(ValueArithmetic::compare);
        return items;
    }

    private static Object extreme(List<Object> arguments, boolean smallest) {
        if (arguments.size() == 1 && arguments.get(0) instanceof ColumnVector column) {
            return column.extreme(smallest);
        }
        return ValueArithmetic.extreme(arguments.size() == 1 ? values(arguments.get(0))
                : arguments.stream().map(FormulaEvaluator::single).toList(), smallest);
    }

    /** 컬럼과 목록만 훑을 수 있다 — 표를 훑으면 값이 아니라 표가 나온다. */
    private static List<Object> values(Object value) {
        if (value instanceof ColumnVector column) {
            return column.toList();
        }
        if (value instanceof List<?> items) {
            return new ArrayList<>(items);
        }
        throw new TemplateEvalException(TemplateRule.SYNTAX, "this value cannot be iterated");
    }

    /** 파이썬처럼 마지막으로 본 피연산자를 그대로 돌려준다 — {@code a or 0} 이 {@code a} 가 된다. */
    private Object logical(Formula.Logical logical) {
        Object value = null;
        for (Formula operand : logical.operands()) {
            value = value(operand);
            if (truthy(value) != logical.conjunction()) {
                return value;
            }
        }
        return value;
    }

    /** 컬럼은 참·거짓이 없다 — 여러 값을 한 번에 판정하라는 요구라 조용히 답하면 안 된다. */
    static boolean truthy(Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean flag) {
            return flag;
        }
        if (value instanceof String text) {
            return !text.isEmpty();
        }
        if (value instanceof List<?> items) {
            return !items.isEmpty();
        }
        if (ValueArithmetic.isNumber(value)) {
            return ValueArithmetic.compare(value, BigInteger.ZERO) != 0;
        }
        if (value instanceof ColumnVector || value instanceof ResultTable || value instanceof ResultTables) {
            throw new TemplateEvalException(TemplateRule.NOT_A_VALUE, "a column or table cannot be used as a condition");
        }
        return true;
    }
}
