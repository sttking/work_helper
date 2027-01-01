package com.daquv.quvi.service.answertemplate;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * 수치 모델과 연산 — 답변 문장에 실릴 수를 <b>세는</b> 자리.
 *
 * <p><b>수는 세 갈래로만 산다</b>: 정수는 {@link BigInteger}, 정확 십진은 {@link BigDecimal},
 * 근사는 {@link Double}. <b>근사 갈래는 우리가 만들지 않는다</b> — 소스 컬럼이 이미 FLOAT/DOUBLE
 * 이었거나 지수가 정수가 아닐 때만 생긴다. 두 정수를 나눈 결과가 {@code double} 로 내려앉지 않는
 * 것이 이 클래스가 있는 이유다.
 *
 * <p>나눗셈의 {@link MathContext#DECIMAL128} 은 유한 십진이 아닌 몫(1/3)에서만 개입한다.
 */
final class ValueArithmetic {

    private static final MathContext DIVISION = MathContext.DECIMAL128;

    private ValueArithmetic() {
    }

    // ── 분류 ────────────────────────────────────────────────────────────────

    static boolean isNumber(Object value) {
        return value instanceof Number || value instanceof Boolean;
    }

    /** 숫자를 세 갈래 중 하나로. 숫자가 아니면, 또는 {@link #MAX_DIGITS} 를 넘는 정확한 수면 예외. */
    static Object normalize(Object value) {
        if (value instanceof BigInteger integer) {
            return requireSentenceSize(integer);
        }
        if (value instanceof BigDecimal decimal) {
            return requireSentenceSize(decimal);
        }
        if (value instanceof Double) {
            return value;
        }
        if (value instanceof Boolean flag) {
            return flag ? BigInteger.ONE : BigInteger.ZERO;
        }
        if (value instanceof Byte || value instanceof Short || value instanceof Integer
                || value instanceof Long) {
            return BigInteger.valueOf(((Number) value).longValue());
        }
        if (value instanceof Float number) {
            // float 은 double 로 넓힐 때 십진 최단표현을 거쳐야 0.1f 가 0.10000000149… 로 벌어지지 않는다.
            return Double.parseDouble(number.toString());
        }
        if (value instanceof Number number) {
            try {
                return requireSentenceSize(new BigDecimal(number.toString()));
            } catch (NumberFormatException e) {
                return number.doubleValue();
            }
        }
        throw new TemplateEvalException(TemplateRule.NOT_A_NUMBER, "not a number: " + ValueText.text(value));
    }

    /** 정확한 수의 정수부·소수부 각각의 자릿수 상한 — 문장에 넣을 수 있는 수를 한참 넘는다. 상한 안의 두 수는 어느 연산도 싸다. */
    static final int MAX_DIGITS = 1000;

    private static final BigInteger DIGITS_LIMIT = BigInteger.TEN.pow(MAX_DIGITS);

    // 짧은 글자가 큰 수가 된다 — 리터럴 1e999999999 는 열한 글자다. 크기는 곧 toPlainString 의 문자열 길이이자
    // add·setScale 의 자리 맞춤 비용이라, 거르지 않으면 요청 스레드가 분 단위 CPU 를 쓰거나 OutOfMemoryError 로
    // 인스턴스의 모든 turn 을 넘어뜨린다. 연산에 들어오는 수를 모두 normalize 에서 막으므로 연산 한 번이 키울 수 있는
    // 크기는 상한의 몇 배에 그친다.
    static BigInteger requireSentenceSize(BigInteger integer) {
        if (integer.abs().compareTo(DIGITS_LIMIT) >= 0) {
            throw tooLarge();
        }
        return integer;
    }

    static BigDecimal requireSentenceSize(BigDecimal decimal) {
        if (decimal.scale() > MAX_DIGITS || (long) decimal.precision() - decimal.scale() > MAX_DIGITS) {
            throw tooLarge();
        }
        return decimal;
    }

    static TemplateEvalException tooLarge() {
        return new TemplateEvalException(TemplateRule.OTHER, "this number is too large to put in a sentence"
                + " (over " + MAX_DIGITS + " digits before or after the point) — compute a smaller value or round it in the SQL");
    }

    static boolean isApproximate(Object normalized) {
        return normalized instanceof Double;
    }

    static boolean isIntegral(Object normalized) {
        return normalized instanceof BigInteger;
    }

    // ── 연산 ────────────────────────────────────────────────────────────────

    static Object add(Object left, Object right) {
        if (left instanceof String || right instanceof String) {
            if (left instanceof String a && right instanceof String b) {
                return a + b;
            }
            throw new TemplateEvalException(TemplateRule.NOT_A_NUMBER, "a string and a number cannot be added");
        }
        Object a = normalize(left);
        Object b = normalize(right);
        return switch (rank(a, b)) {
            case 0 -> big(a).add(big(b));
            case 1 -> dec(a).add(dec(b));
            default -> dbl(a) + dbl(b);
        };
    }

    static Object subtract(Object left, Object right) {
        Object a = normalize(left);
        Object b = normalize(right);
        return switch (rank(a, b)) {
            case 0 -> big(a).subtract(big(b));
            case 1 -> dec(a).subtract(dec(b));
            default -> dbl(a) - dbl(b);
        };
    }

    static Object multiply(Object left, Object right) {
        Object a = normalize(left);
        Object b = normalize(right);
        return switch (rank(a, b)) {
            case 0 -> big(a).multiply(big(b));
            case 1 -> dec(a).multiply(dec(b));
            default -> dbl(a) * dbl(b);
        };
    }

    static Object divide(Object left, Object right) {
        Object a = normalize(left);
        Object b = normalize(right);
        requireNonZero(b);
        if (rank(a, b) == 2) {
            return dbl(a) / dbl(b);
        }
        return dec(a).divide(dec(b), DIVISION);
    }

    static Object floorDivide(Object left, Object right) {
        Object a = normalize(left);
        Object b = normalize(right);
        requireNonZero(b);
        if (rank(a, b) == 2) {
            return Math.floor(dbl(a) / dbl(b));
        }
        return floorQuotient(dec(a), dec(b));
    }

    static Object modulo(Object left, Object right) {
        Object a = normalize(left);
        Object b = normalize(right);
        requireNonZero(b);
        if (rank(a, b) == 2) {
            return dbl(a) - dbl(b) * Math.floor(dbl(a) / dbl(b));
        }
        BigDecimal remainder = dec(a).subtract(dec(b).multiply(new BigDecimal(floorQuotient(dec(a), dec(b)))));
        return rank(a, b) == 0 ? remainder.toBigIntegerExact() : remainder;
    }

    static Object power(Object base, Object exponent) {
        Object a = normalize(base);
        Object b = normalize(exponent);
        if (isIntegral(b) && big(b).signum() >= 0 && big(b).bitLength() < 20) {
            int e = big(b).intValueExact();
            if (isIntegral(a)) {
                requireSmallPower(big(a).abs().bitLength() - 1L, 0, e);
                return big(a).pow(e);
            }
            if (!isApproximate(a)) {
                // 음의 scale 도 자란다 — 1e999 ** 500000 은 가수 1 이라 비트로는 작아도 5억 자리다.
                requireSmallPower(dec(a).unscaledValue().abs().bitLength() - 1L, Math.abs(dec(a).scale()), e);
                return dec(a).pow(e);
            }
        }
        // 지수가 정수가 아니면 결과는 대개 무리수다 — 여기서만 근사 갈래가 새로 생긴다.
        return Math.pow(dbl(a), dbl(b));
    }

    /** 거듭제곱 결과의 크기 상한(비트) — 문장에 넣을 수 있는 수를 한참 넘는다. 상한 안이면 계산 비용도 작다. */
    static final long MAX_POWER_BITS = 4096;

    // 템플릿은 LLM 이 쓴 글이고 요청 스레드에서 계산된다. 지수 상한만으로는 거듭제곱을 겹쳐 수억 비트를 요구할 수 있어,
    // 계산은 분 단위 CPU 를 쓰고 OutOfMemoryError(구멍의 RuntimeException 그물로 잡히지 않는다)로 인스턴스의 모든 turn 을
    // 넘어뜨린다 — 계산 전에 결과 크기를 어림해 거절한다.
    private static void requireSmallPower(long baseBits, int scale, int exponent) {
        if (baseBits * exponent > MAX_POWER_BITS || (long) scale * exponent > MAX_POWER_BITS) {
            throw new TemplateEvalException(TemplateRule.OTHER, "this power is too large to put in a sentence"
                    + " (over " + MAX_POWER_BITS + " bits) — compute a smaller value or round it in the SQL");
        }
    }

    static Object negate(Object value) {
        Object a = normalize(value);
        return switch (kind(a)) {
            case 0 -> big(a).negate();
            case 1 -> dec(a).negate();
            default -> -dbl(a);
        };
    }

    static Object absolute(Object value) {
        Object a = normalize(value);
        return switch (kind(a)) {
            case 0 -> big(a).abs();
            case 1 -> dec(a).abs();
            default -> Math.abs(dbl(a));
        };
    }

    /**
     * 자리수를 지정하지 않으면 정수로 접는다 — 반올림은 {@link RoundingMode#HALF_EVEN}
     * ({@link ValueFormat} 과 같은 이유).
     */
    static Object round(Object value, Integer digits) {
        BigDecimal exact = exact(normalize(value));
        if (digits == null) {
            return exact.setScale(0, RoundingMode.HALF_EVEN).toBigIntegerExact();
        }
        BigDecimal rounded = exact.setScale(digits, RoundingMode.HALF_EVEN);
        return isApproximate(normalize(value)) ? (Object) rounded.doubleValue() : rounded;
    }

    static BigInteger toInteger(Object value) {
        Object a = normalize(value);
        // 파이썬 int() 는 0 쪽으로 자른다 — 반올림이 아니다.
        return isIntegral(a) ? big(a) : exact(a).toBigInteger();
    }

    static double toDouble(Object value) {
        return dbl(normalize(value));
    }

    /** 정확한 십진값. 실수는 <b>이진 실제값</b>으로 편다 — {@link ValueFormat} 의 반올림 근거. */
    static BigDecimal exact(Object normalized) {
        return switch (kind(normalized)) {
            case 0 -> new BigDecimal(big(normalized));
            case 1 -> dec(normalized);
            default -> exactBinary(dbl(normalized));
        };
    }

    // ── 비교 ────────────────────────────────────────────────────────────────

    static int compare(Object left, Object right) {
        if (left instanceof String a && right instanceof String b) {
            return a.compareTo(b);
        }
        Object a = normalize(left);
        Object b = normalize(right);
        if (rank(a, b) == 2) {
            return Double.compare(dbl(a), dbl(b));
        }
        return dec(a).compareTo(dec(b));
    }

    /** 내장 {@code min}·{@code max} — null 만 뺀다. 컬럼과 목록이 이 하나를 같이 써야 둘의 답이 갈라지지 않는다. */
    static Object extreme(Iterable<?> values, boolean smallest) {
        Object best = null;
        for (Object value : values) {
            if (value == null) {
                continue;
            }
            if (best == null || (compare(value, best) < 0) == smallest) {
                best = value;
            }
        }
        if (best == null) {
            throw new TemplateEvalException(TemplateRule.EMPTY_AGGREGATE, "there are no values to compare");
        }
        return best;
    }

    static boolean equal(Object left, Object right) {
        if (left == null || right == null) {
            return left == right;
        }
        if (isNumber(left) && isNumber(right)) {
            return compare(left, right) == 0;
        }
        return left.equals(right);
    }

    // ── 내부 ────────────────────────────────────────────────────────────────

    private static void requireNonZero(Object normalized) {
        boolean zero = switch (kind(normalized)) {
            case 0 -> big(normalized).signum() == 0;
            case 1 -> dec(normalized).signum() == 0;
            default -> dbl(normalized) == 0.0;
        };
        if (zero) {
            throw new TemplateDivisionByZeroException("division by zero");
        }
    }

    /** 파이썬의 floor 나눗셈은 음수에서 -무한대 쪽으로 내린다 — {@code -7 // 2 == -4}. */
    private static BigInteger floorQuotient(BigDecimal dividend, BigDecimal divisor) {
        BigDecimal[] quotientAndRemainder = dividend.divideAndRemainder(divisor);
        BigInteger quotient = quotientAndRemainder[0].toBigInteger();
        boolean opposite = dividend.signum() * divisor.signum() < 0;
        return opposite && quotientAndRemainder[1].signum() != 0 ? quotient.subtract(BigInteger.ONE) : quotient;
    }

    private static BigDecimal exactBinary(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            throw new TemplateEvalException(TemplateRule.NOT_A_NUMBER, "a number that is not finite cannot go into a sentence: " + value);
        }
        return new BigDecimal(value);
    }

    private static int kind(Object normalized) {
        if (normalized instanceof BigInteger) {
            return 0;
        }
        return normalized instanceof BigDecimal ? 1 : 2;
    }

    private static int rank(Object a, Object b) {
        return Math.max(kind(a), kind(b));
    }

    private static BigInteger big(Object normalized) {
        return (BigInteger) normalized;
    }

    private static BigDecimal dec(Object normalized) {
        return normalized instanceof BigDecimal decimal ? decimal : new BigDecimal(big(normalized));
    }

    private static double dbl(Object normalized) {
        return ((Number) normalized).doubleValue();
    }
}
