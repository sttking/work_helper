package com.daquv.quvi.service.eval.canon;

import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.service.eval.spill.Cursor;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * 가로로 편 쪽의 구분 값(피벗 조건의 SQL 리터럴)을 긴 형태의 셀로 만든다.
 *
 * <p>가로 형태에는 구분 값이 셀로 있던 적이 없고 리터럴 글자뿐이라(월 {@code '1'} 이든 {@code 1} 이든 같은 "1") 그
 * 값의 타입은 편 쪽에서 알 수 없다. 타입은 상대 결과가 가진다 — 상대에 모든 구분 값이 숫자로 들어 있는 열이 있으면 그
 * 타입(숫자)을 따르고, 아니면 글자로 둔다. 비교기는 문자열을 숫자로 읽지 않으므로 이 자리에서 타입을 맞춰 두어야 한다.
 */
final class LabelCells {

    // 평범한 표기 — 앞자리 0("01")은 숫자가 아니라 코드다.
    private static final Pattern PLAIN_NUMBER = Pattern.compile("-?(0|[1-9][0-9]*)(\\.[0-9]+)?");

    private static final Function<String, Object> AS_TEXT = label -> label;

    private LabelCells() {
    }

    /**
     * @param labels       구분 값의 SQL 리터럴 글자
     * @param other        타입을 가져올 상대 결과
     * @param onlyColumnAt 상대의 이 열만 본다. 음수면 모든 열
     * @return 글자 → 셀. 숫자로 맞추지 않으면 글자 그대로
     */
    static Function<String, Object> against(Collection<String> labels, SqlResult other, int onlyColumnAt) {
        Map<String, BigDecimal> numbers = new LinkedHashMap<>();
        for (String label : labels) {
            if (label == null || !PLAIN_NUMBER.matcher(label).matches()) return AS_TEXT;
            numbers.put(label, new BigDecimal(label));
        }
        if (numbers.isEmpty()) return AS_TEXT;

        Set<BigDecimal> wanted = new HashSet<>();
        for (BigDecimal n : numbers.values()) wanted.add(n.stripTrailingZeros());

        int width = other.columnCount();
        boolean[] numeric = new boolean[width];
        List<Set<BigDecimal>> seen = new ArrayList<>();
        for (int i = 0; i < width; i++) {
            numeric[i] = onlyColumnAt < 0 || i == onlyColumnAt;
            seen.add(new HashSet<>());
        }
        try (Cursor<Object[]> rows = Cursor.of(other.rows())) {
            while (rows.hasNext()) {
                Object[] row = rows.next();
                for (int i = 0; i < width && i < row.length; i++) {
                    if (!numeric[i] || row[i] == null) continue;
                    BigDecimal value = asNumber(row[i]);
                    if (value == null) {
                        numeric[i] = false;
                        continue;
                    }
                    BigDecimal key = value.stripTrailingZeros();
                    if (wanted.contains(key)) seen.get(i).add(key);
                }
            }
        }
        for (int i = 0; i < width; i++) {
            if (numeric[i] && seen.get(i).size() == wanted.size()) return numbers::get;
        }
        return AS_TEXT;
    }

    private static BigDecimal asNumber(Object cell) {
        if (!(cell instanceof Number n)) return null;
        try {
            return n instanceof BigDecimal b ? b : new BigDecimal(n.toString());
        } catch (NumberFormatException e) {
            return null; // NaN·Infinity
        }
    }
}
