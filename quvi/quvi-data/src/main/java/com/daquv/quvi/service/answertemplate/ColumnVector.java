package com.daquv.quvi.service.answertemplate;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

/**
 * 결과표 컬럼 하나 — 답변 템플릿이 집계를 거는 유일한 대상.
 *
 * <p>전 행 값을 든다 — 표본으로 세면 틀린 값이 된다.
 */
abstract sealed class ColumnVector permits ColumnVector.Full {

    private final String name;

    ColumnVector(String name) {
        this.name = name;
    }

    String name() {
        return name;
    }

    abstract int size();

    abstract List<Object> toList();

    /** 음수는 뒤에서부터 — {@code .iloc[-1]}. */
    abstract Object at(int index);

    /** null·NaN 을 뺀 셀의 합. 비어 있으면 0 — 값이 없다는 것과 합이 0 이라는 것을 구분하지 않는다(집계의 관례). */
    abstract Object sum();

    /** 비어 있지 않은 셀의 수. 행 수({@code len})와 다르다. */
    abstract BigInteger count();

    /** 내장 {@code sum(컬럼)} — null 도 NaN 도 빼지 않고 0 부터 더한다. */
    abstract Object total();

    /** 내장 {@code min(컬럼)}·{@code max(컬럼)} — null 만 뺀다. */
    abstract Object extreme(boolean smallest);

    /**
     * 셀 값이 하나도 없으면 <b>평균은 값이 아니다</b> — 문장에 {@code nan} 을 싣는 대신 평가를
     * 실패시켜 결과표를 가리키는 문구로 마감하게 한다.
     */
    Object mean() {
        BigInteger present = count();
        if (present.signum() == 0) {
            throw new TemplateEvalException(TemplateRule.EMPTY_AGGREGATE, "'" + name + "' has no values to average");
        }
        return ValueArithmetic.divide(sum(), present);
    }

    TemplateEvalException outOfRange(int index) {
        return new TemplateEvalException(TemplateRule.POSITION_OUT_OF_RANGE,
                "'" + name + "' has no value at position " + index + " (rows: " + size() + ")");
    }

    @Override
    public String toString() {
        return "컬럼 '" + name + "'";
    }

    /** 전 행 값 — 캐리어에서 온 JVM scalar 그대로다(라벨 인덱스 없음, 위치만 있다). null 은 자리를 지킨다. */
    static final class Full extends ColumnVector {

        private final List<Object> values;

        Full(String name, List<Object> values) {
            super(name);
            this.values = values;
        }

        @Override
        int size() {
            return values.size();
        }

        @Override
        List<Object> toList() {
            return values;
        }

        @Override
        Object at(int index) {
            int resolved = index < 0 ? values.size() + index : index;
            if (resolved < 0 || resolved >= values.size()) {
                throw outOfRange(index);
            }
            return values.get(resolved);
        }

        @Override
        Object sum() {
            Object total = BigInteger.ZERO;
            for (Object value : present()) {
                total = ValueArithmetic.add(total, value);
            }
            return total;
        }

        @Override
        BigInteger count() {
            return BigInteger.valueOf(present().size());
        }

        @Override
        Object total() {
            Object accumulated = BigInteger.ZERO;
            for (Object value : values) {
                accumulated = ValueArithmetic.add(accumulated, value);
            }
            return accumulated;
        }

        @Override
        Object extreme(boolean smallest) {
            return ValueArithmetic.extreme(values, smallest);
        }

        /** NaN 도 빠진다 — 소스가 FLOAT 컬럼에 실어 보낸 결측이라 null 과 같은 뜻이다. */
        private List<Object> present() {
            List<Object> present = new ArrayList<>(values.size());
            for (Object value : values) {
                if (value != null && !(value instanceof Double number && Double.isNaN(number))) {
                    present.add(value);
                }
            }
            return present;
        }
    }
}
