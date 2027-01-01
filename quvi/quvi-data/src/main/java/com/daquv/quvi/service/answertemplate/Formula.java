package com.daquv.quvi.service.answertemplate;

import java.util.List;

/**
 * 템플릿 구멍 하나가 담는 계산 — <b>닫힌 문법</b>이다.
 *
 * <p>여기 없는 것은 받지 않는다. 표(frame)를 내는 것(groupby·정렬·필터), lambda 가 필요한 것
 * (apply·map), 컴프리헨션, dict/set 리터럴은 node 자체가 없어서 파서에서 떨어진다 — 평가기가
 * 런타임에 판정하지 않는다.
 *
 * <p>{@link Name} 만은 무엇을 가리키는지가 데이터에 달렸다({@code df}·표 이름·표가 하나일 때의
 * 맨이름 컬럼). 그 해석은 {@link FormulaEvaluator} 가 결과표 집합을 보고 한 번에 한다.
 */
sealed interface Formula {

    /** 수·문자열·{@code True}/{@code False}/{@code None}. */
    record Literal(Object value) implements Formula {
    }

    record Name(String id) implements Formula {
    }

    /** {@code owner['key']} — 키는 반드시 문자열 리터럴이다. */
    record Column(Formula owner, String key) implements Formula {
    }

    /** {@code source[i]} · {@code source.iloc[i]} */
    record Element(Formula source, Formula index) implements Formula {
    }

    record Aggregate(Aggregation kind, Formula source) implements Formula {
    }

    /** 내장 함수 호출 — 이름은 {@link FormulaEvaluator} 가 아는 것만 파서가 통과시킨다. */
    record Call(String name, List<Formula> arguments) implements Formula {
    }

    record Binary(BinaryOperator operator, Formula left, Formula right) implements Formula {
    }

    record Negate(Formula operand) implements Formula {
    }

    record Not(Formula operand) implements Formula {
    }

    /** 연쇄 비교 {@code a < b <= c} — {@code operands.size() == operators.size() + 1}. */
    record Comparison(List<Formula> operands, List<CompareOperator> operators) implements Formula {
    }

    /** {@code and}(conjunction) / {@code or} */
    record Logical(boolean conjunction, List<Formula> operands) implements Formula {
    }

    /** {@code whenTrue if test else whenFalse} */
    record Conditional(Formula test, Formula whenTrue, Formula whenFalse) implements Formula {
    }

    enum Aggregation {
        SUM, MEAN, COUNT, TO_LIST
    }

    enum BinaryOperator {
        ADD, SUBTRACT, MULTIPLY, DIVIDE, FLOOR_DIVIDE, MODULO, POWER
    }

    enum CompareOperator {
        EQUAL, NOT_EQUAL, LESS, LESS_OR_EQUAL, GREATER, GREATER_OR_EQUAL
    }
}
