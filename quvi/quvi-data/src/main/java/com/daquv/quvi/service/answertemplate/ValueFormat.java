package com.daquv.quvi.service.answertemplate;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;

/**
 * 형식 지정자 {@code [+][,][.N][f|d]} 를 적용한다 — 답변 템플릿이 실제로 쓰는 것 전부다.
 *
 * <p><b>why 직접 구현인가</b>: {@code String.format} 으로 대체할 수 없다. 자바는 HALF_UP,
 * 프롬프트가 지시하는 표기의 출처(CPython)는 <b>half-even</b> 이라 {@code {2.5:.0f}} 가 각각
 * {@code 3} 과 {@code 2} 로 갈린다. 금액 답변이 통째로 {@code ,.0f} 를 타므로 반올림 방향이
 * 곧 답의 정오다.
 *
 * <p><b>함정</b>: 실수의 half-even 은 십진 최단표현이 아니라 <b>실제 이진값</b>에 걸어야 같아진다
 * ({@code BigDecimal.valueOf(d)} 가 아니라 {@code new BigDecimal(d)} —
 * {@link ValueArithmetic#exact}).
 */
final class ValueFormat {

    /** 자릿수 상한 — {@code setScale} 이 자릿수만큼 문자열을 만들므로 모델이 쓴 값을 그대로 넘기면 안 된다. */
    static final int MAX_PRECISION = 20;

    private ValueFormat() {
    }

    static String format(Object value, String spec, String language) {
        if (spec == null || spec.isEmpty()) {
            return ValueText.text(value, language);
        }
        Spec parsed = Spec.parse(spec);
        if (!ValueArithmetic.isNumber(value)) {
            return formatText(ValueText.text(value, language), parsed);
        }
        Object number = ValueArithmetic.normalize(value);
        boolean negative = ValueArithmetic.compare(number, BigInteger.ZERO) < 0;
        Object magnitude = negative ? ValueArithmetic.absolute(number) : number;
        String body = switch (parsed.type()) {
            case 'd' -> group(integral(magnitude, parsed).toString(), parsed);
            case 'f' -> fixed(magnitude, parsed.precision() < 0 ? 6 : parsed.precision(), parsed);
            default -> untyped(magnitude, parsed);
        };
        return negative ? "-" + body : parsed.signed() ? "+" + body : body;
    }

    /**
     * {@code d} 는 소수부를 <b>버리지 않는다</b> — 버리면 사용자가 반올림된 줄 알고 읽는 자리에
     * 잘린 값이 나간다. 값이 정수가 아니면 답 대신 폴백으로 보낸다.
     *
     * <p>판정은 타입이 아니라 <b>값</b>이다 — {@code DECIMAL(10,2)} 합계 {@code 300.00} 은 정수라
     * 통과한다. 타입으로 자르면 금액 컬럼의 {@code :,d} 가 데이터와 무관하게 늘 폴백이 된다.
     */
    private static BigInteger integral(Object magnitude, Spec spec) {
        BigDecimal exact = ValueArithmetic.exact(magnitude);
        try {
            return exact.toBigIntegerExact();
        } catch (ArithmeticException e) {
            throw new TemplateEvalException(TemplateRule.FORMAT_SPEC,
                    "format '" + spec.source() + "' applies to integers only: " + exact.toPlainString());
        }
    }

    private static String formatText(String text, Spec spec) {
        if (spec.type() != 0 || spec.grouping() || spec.signed()) {
            throw new TemplateEvalException(TemplateRule.FORMAT_SPEC,
                    "format '" + spec.source() + "' applies to numbers only");
        }
        return spec.precision() >= 0 && spec.precision() < text.length()
                ? text.substring(0, spec.precision()) : text;
    }

    private static String fixed(Object magnitude, int precision, Spec spec) {
        String plain = ValueArithmetic.exact(magnitude)
                .setScale(precision, RoundingMode.HALF_EVEN).toPlainString();
        int dot = plain.indexOf('.');
        return dot < 0 ? group(plain, spec)
                : group(plain.substring(0, dot), spec) + plain.substring(dot);
    }

    /** 형식 문자가 없으면 자리 구분만 얹는다 — {@code {v:,}}. */
    private static String untyped(Object magnitude, Spec spec) {
        if (spec.precision() >= 0) {
            throw new TemplateEvalException(TemplateRule.FORMAT_SPEC, "a precision needs the type letter 'f': " + spec.source());
        }
        String plain = ValueText.text(magnitude);
        int dot = plain.indexOf('.');
        return dot < 0 ? group(plain, spec)
                : group(plain.substring(0, dot), spec) + plain.substring(dot);
    }

    private static String group(String digits, Spec spec) {
        if (!spec.grouping() || !isDigits(digits)) {
            // 지수 표기(1e+16)에 자리 구분을 넣으면 1e,+16 같은 글자가 나온다.
            return digits;
        }
        StringBuilder grouped = new StringBuilder();
        int seen = 0;
        for (int i = digits.length() - 1; i >= 0; i--) {
            grouped.append(digits.charAt(i));
            if (++seen % 3 == 0 && i > 0) {
                grouped.append(',');
            }
        }
        return grouped.reverse().toString();
    }

    private static boolean isDigits(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (!Character.isDigit(text.charAt(i))) {
                return false;
            }
        }
        return !text.isEmpty();
    }

    /**
     * @param signed    0 이상에도 {@code +} 를 붙인다 — 증감을 쓰는 문장의 표기
     * @param precision 소수 자릿수. 지정이 없으면 {@code -1}
     */
    private record Spec(boolean signed, boolean grouping, int precision, char type, String source) {

        static Spec parse(String spec) {
            boolean signed = spec.charAt(0) == '+';
            int cursor = signed ? 1 : 0;
            boolean grouping = cursor < spec.length() && spec.charAt(cursor) == ',';
            cursor += grouping ? 1 : 0;

            int precision = -1;
            if (cursor < spec.length() && spec.charAt(cursor) == '.') {
                int start = ++cursor;
                while (cursor < spec.length() && Character.isDigit(spec.charAt(cursor))) {
                    cursor++;
                }
                if (cursor == start) {
                    throw new TemplateEvalException(TemplateRule.FORMAT_SPEC, "the precision is empty: " + spec);
                }
                String digits = spec.substring(start, cursor);
                if (digits.length() > 2 || Integer.parseInt(digits) > MAX_PRECISION) {
                    throw new TemplateEvalException(TemplateRule.FORMAT_SPEC,
                            "the precision is at most " + MAX_PRECISION + ": " + spec);
                }
                precision = Integer.parseInt(digits);
            }

            char type = 0;
            if (cursor < spec.length()) {
                type = spec.charAt(cursor++);
            }
            if (cursor != spec.length() || (type != 0 && type != 'f' && type != 'd')) {
                throw new TemplateEvalException(TemplateRule.FORMAT_SPEC, "cannot read the format: " + spec);
            }
            return new Spec(signed, grouping, precision, type, spec);
        }
    }
}
