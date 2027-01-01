package com.daquv.quviagent.workspace;

import java.math.BigDecimal;

/**
 * 스프레드시트에 내려가는 글자 칸의 수식 방어 — Excel 은 {@code = + - @} 나 탭·CR 로 시작하는 칸을 수식으로 실행하므로
 * DB 의 글자가 받은 사람의 PC 에서 돌지 않게 앞에 {@code '} 를 붙인다.
 *
 * <p>숫자로 읽히는 글자({@code -10})는 그대로 둔다 — 붙이면 음수가 글자가 된다.
 */
public final class FormulaGuard {

    private FormulaGuard() {}

    public static boolean startsLikeFormula(String value) {
        if (value.isEmpty()) {
            return false;
        }
        char first = value.charAt(0);
        if (first != '=' && first != '+' && first != '-' && first != '@' && first != '\t' && first != '\r') {
            return false;
        }
        try {
            new BigDecimal(value);
            return false;
        } catch (NumberFormatException e) {
            return true;
        }
    }

    public static String guarded(String value) {
        return startsLikeFormula(value) ? "'" + value : value;
    }
}
