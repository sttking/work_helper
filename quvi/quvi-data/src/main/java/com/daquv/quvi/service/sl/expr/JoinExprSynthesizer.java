package com.daquv.quvi.service.sl.expr;

import java.util.ArrayList;
import java.util.List;

/**
 * v1.6.0 이전 join 4-tuple (`from_model_name`, `to_model_name`, `left_column`, `right_column`) 을
 * 단일 ON-절 표현(`expr`)으로 합성한다.
 *
 * <p>v1.6.0 DB migration({@code SimplifySemanticJoinMigration})과 SL import의 legacy 호환 양쪽이
 * 동일 결과를 내야 하므로 logic을 단일 utility로 공유한다.
 */
public final class JoinExprSynthesizer {

    private JoinExprSynthesizer() {}

    /**
     * 4-tuple → "fromTable.left = toTable.right [AND fromTable.left2 = toTable.right2 ...]" 합성.
     * fromTable 또는 toTable 이 null/blank, 또는 컬럼이 없으면 null.
     */
    public static String synthesize(String fromTable, String toTable, String leftColumn, String rightColumn) {
        if (fromTable == null || fromTable.isBlank()) return null;
        if (toTable == null || toTable.isBlank()) return null;
        List<String> lefts = parseColumns(leftColumn);
        List<String> rights = parseColumns(rightColumn);
        if (lefts.isEmpty() || rights.isEmpty()) return null;
        int n = Math.min(lefts.size(), rights.size());
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            if (i > 0) sb.append(" AND ");
            sb.append(fromTable).append('.').append(lefts.get(i))
              .append(" = ")
              .append(toTable).append('.').append(rights.get(i));
        }
        return sb.toString();
    }

    /**
     * 합성 결과와 기존 expr 결합. 둘 다 있으면 "(synth) AND (oldExpr)", 한쪽만 있으면 그쪽만.
     * 둘 다 비면 null.
     */
    public static String combine(String synth, String oldExpr) {
        boolean synthOk = synth != null && !synth.isBlank();
        boolean exprOk = oldExpr != null && !oldExpr.trim().isEmpty();
        if (synthOk && exprOk) {
            return "(" + synth + ") AND (" + oldExpr.trim() + ")";
        }
        if (synthOk) return synth;
        if (exprOk) return oldExpr.trim();
        return null;
    }

    /**
     * left/right column legacy 표현은 string 또는 ["a","b"] list 직렬화 둘 다 가능했다.
     * 두 형태 모두 List<String>으로 정규화.
     */
    public static List<String> parseColumns(String value) {
        List<String> out = new ArrayList<>();
        if (value == null) return out;
        String trimmed = value.trim();
        if (trimmed.isEmpty()) return out;
        if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
            String inner = trimmed.substring(1, trimmed.length() - 1).trim();
            if (inner.isEmpty()) return out;
            for (String part : inner.split(",")) {
                String p = part.trim();
                if ((p.startsWith("\"") && p.endsWith("\"")) || (p.startsWith("'") && p.endsWith("'"))) {
                    p = p.substring(1, p.length() - 1);
                }
                if (!p.isEmpty()) out.add(p);
            }
            return out;
        }
        out.add(trimmed);
        return out;
    }
}
