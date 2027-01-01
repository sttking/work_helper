package com.daquv.quvi.service.nl2sql;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 답변 SQL 하나의 모양 — 질의 유형과, 같은 질문끼리 묶는 키. 둘 다 Query Breakdown 다섯 칸과 그 답이 쓴 Semantic Table 만
 * 읽는다. LLM 도 질문 문장도 보지 않으므로 같은 답은 언제 다시 세어도 같은 유형·같은 키다.
 *
 * <p>키는 별칭·table 한정자·값·나열 순서를 버린다 — LLM 이 같은 질문에 매번 조금씩 다르게 쓰는 자리라, 남기면 같은
 * 질문이 여러 묶음으로 갈린다. 대신 "서울 매출" 과 "부산 매출" 은 한 묶음이다(값이 다를 뿐 같은 질문의 꼴).
 */
public final class QuestionShape {

    /** 질의 유형. wire 값은 이름 그대로다 — 표시 문자열은 화면이 갖는다. */
    public enum Type {
        /** 집계 지표만 — "어제 매출 얼마야" */
        SINGLE_VALUE,
        /** 지표 + 분류 기준 — "거래처별 매출" */
        GROUPED,
        /** 정렬 기준 + 개수 제한 — "매출 top 10 거래처" */
        TOP_N,
        /** 집계 없는 행 목록 — "이번 달 거래 내역" */
        LIST,
        /** window·CTE·subquery·집합 연산 — 다섯 칸이 질의 전체를 대표하지 못한다 */
        COMPOUND,
        /** 분해가 붙지 않았다 — 판정할 근거가 없다 */
        UNKNOWN
    }

    private static final Pattern WHITESPACE_RUN = Pattern.compile("\\s+");

    private QuestionShape() {
    }

    /** 이 중 하나라도 있으면 다섯 칸이 질의 전체를 대표하지 못한다. */
    private static final List<String> COMPOSITE_FEATURES =
            List.of("has_cte", "has_subquery", "has_union", "has_window_function");

    /**
     * @param breakdown 그 항목의 Query Breakdown. null·missing 이면 근거 없음
     * @param features  같은 분석의 구조 신호({@code has_cte} 등). null 이면 분해에 보이는 window·집합 연산만 본다
     */
    public static Type classify(JsonNode breakdown, Map<String, Boolean> features) {
        if (breakdown == null || !breakdown.isObject()) {
            return Type.UNKNOWN;
        }
        JsonNode metrics = breakdown.path("metrics");
        boolean windowed = false;
        boolean aggregated = false;
        for (JsonNode m : metrics) {
            windowed |= m.has("window");
            aggregated |= m.path("aggregated").asBoolean(false);
        }
        // 복합은 구조만이다 — partial 은 건너뛴 행(OFFSET)·비율 제한·따로 둔 조건에도 서서, 그것으로 가르면
        // "11–20위" 가 순위 질문에서 빠진다.
        boolean composite = features != null
                && COMPOSITE_FEATURES.stream().anyMatch(key -> Boolean.TRUE.equals(features.get(key)));
        if (composite || breakdown.has("set_operation") || windowed) {
            return Type.COMPOUND;
        }
        boolean grouped = breakdown.path("group_by").size() > 0;
        if (breakdown.path("order_by").size() > 0 && hasRowLimit(breakdown)) {
            return Type.TOP_N;
        }
        if (grouped) {
            return Type.GROUPED;
        }
        return aggregated ? Type.SINGLE_VALUE : Type.LIST;
    }

    // 비율·동률 포함·그룹별·식으로 쓴 제한은 개수가 비고 limit_unstated 만 선다 — 그래도 개수 제한이다.
    private static boolean hasRowLimit(JsonNode breakdown) {
        return breakdown.hasNonNull("limit") || breakdown.path("limit_unstated").asBoolean(false);
    }

    /**
     * 같은 질문끼리 묶는 키. 분해가 없으면 null — 호출자가 질문 문장으로 물러난다.
     *
     * @param usedTables 그 답이 실제로 쓴 Semantic Table 이름. 대소문자는 여기서 접는다
     */
    public static String groupKey(JsonNode breakdown, Set<String> usedTables) {
        if (breakdown == null || !breakdown.isObject()) {
            return null;
        }
        // 분류·정렬 기준이 SELECT 별칭을 가리키면 그 별칭이 선 지표로 바꿔 읽는다 — 별칭은 매번 바뀐다.
        Map<String, String> aliases = new HashMap<>();
        for (JsonNode m : breakdown.path("metrics")) {
            aliases.put(fold(m.path("name").asText()), metricKey(m));
        }
        StringBuilder sb = new StringBuilder();
        section(sb, "m", breakdown.path("metrics"), QuestionShape::metricKey);
        section(sb, "f", breakdown.path("filters"), QuestionShape::filterKey);
        section(sb, "g", breakdown.path("group_by"), g -> groupingKey(g, aliases));
        section(sb, "o", breakdown.path("order_by"),
                o -> groupingKey(o, aliases) + " " + o.path("direction").asText(""));
        // 개수 제한은 있느냐만 — "top 5" 와 "top 10" 은 같은 질문이다.
        sb.append("l:").append(hasRowLimit(breakdown)).append('\n');
        sb.append("d:").append(breakdown.path("distinct").asBoolean(false)).append('\n');
        TreeSet<String> models = new TreeSet<>();
        if (usedTables != null) {
            usedTables.forEach(name -> models.add(fold(name)));
        }
        sb.append("s:").append(String.join(",", models));
        return AnalysisEvidenceRecorder.digest(sb.toString());
    }

    /** 문장이 같은지만 볼 때의 키 — 공백과 대소문자를 접는다. 분해가 없는 답이 이리로 묶인다. */
    public static String textKey(String question) {
        return "q:" + AnalysisEvidenceRecorder.digest(fold(question));
    }

    private interface KeyOf {
        String of(JsonNode entry);
    }

    private static void section(StringBuilder sb, String name, JsonNode list, KeyOf keyOf) {
        TreeSet<String> keys = new TreeSet<>();
        for (JsonNode entry : list) {
            keys.add(keyOf.of(entry));
        }
        sb.append(name).append(':').append(String.join("|", keys)).append('\n');
    }

    // 지표 이름은 별칭일 때가 많다 — 원 column 이 있으면 그것을, 한 column 으로 거슬러 가지 못한 식(COUNT(*)·column 끼리의
    // 산술)이면 짚은 column 들을 쓴다. 이름은 둘 다 없을 때만 — 분해는 원 column 이 이름과 같으면 source_column 을 싣지 않는다.
    private static String metricKey(JsonNode m) {
        String operand;
        if (m.hasNonNull("source_column")) {
            operand = fold(m.get("source_column").asText());
        } else if (m.has("columns")) {
            TreeSet<String> columns = new TreeSet<>();
            for (JsonNode c : m.path("columns")) {
                columns.add(fold(c.path("column").asText()));
            }
            operand = columns.isEmpty() ? "*" : "expr(" + String.join(",", columns) + ")";
        } else {
            operand = fold(m.path("name").asText());
        }
        return m.path("func").asText("") + "(" + (m.path("distinct").asBoolean(false) ? "distinct " : "")
                + operand + ")";
    }

    // 값(literals)은 버리고 column 과 연산자만 — raw 조건은 짚은 column 들로 대신한다.
    private static String filterKey(JsonNode f) {
        String clause = f.path("clause").asText("");
        if (f.hasNonNull("column")) {
            return clause + ":" + fold(f.get("column").asText()) + " " + f.path("op").asText("");
        }
        TreeSet<String> columns = new TreeSet<>();
        for (JsonNode c : f.path("columns")) {
            columns.add(fold(c.path("column").asText()));
        }
        return clause + ":raw(" + String.join(",", columns) + ")";
    }

    // 식으로 묶은 자리는 원문 대신 짚은 column 들로 — 같은 "월별" 을 DATE_TRUNC 로도 TO_CHAR 로도 쓴다.
    private static String groupingKey(JsonNode g, Map<String, String> aliases) {
        if (g.hasNonNull("column")) {
            String column = fold(g.get("column").asText());
            String metric = g.path("from_select").asBoolean(false) ? aliases.get(column) : null;
            return metric != null ? metric : column;
        }
        TreeSet<String> columns = new TreeSet<>();
        for (JsonNode c : g.path("columns")) {
            columns.add(fold(c.path("column").asText()));
        }
        return columns.isEmpty() ? fold(g.path("raw_sql").asText("")) : "expr(" + String.join(",", columns) + ")";
    }

    private static String fold(String text) {
        return text == null ? "" : WHITESPACE_RUN.matcher(text.trim().toLowerCase(Locale.ROOT)).replaceAll(" ");
    }

    /** 한 turn 의 대표 — 분해가 붙은 첫 항목. 하나도 없으면 첫 항목, 항목이 없으면 -1. */
    public static int representativeIndex(List<JsonNode> breakdowns) {
        for (int i = 0; i < breakdowns.size(); i++) {
            JsonNode b = breakdowns.get(i);
            if (b != null && b.isObject()) {
                return i;
            }
        }
        return breakdowns.isEmpty() ? -1 : 0;
    }
}
