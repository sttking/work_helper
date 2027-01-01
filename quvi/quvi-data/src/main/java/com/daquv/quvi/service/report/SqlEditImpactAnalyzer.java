package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.ChipUsageReference;
import com.daquv.quvi.dto.report.SqlEditGrade;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * chip SQL 수정의 영향 등급 판정 — 순수 함수 (DB·LLM 무접촉).
 *
 * <p>판정은 두 입력만 쓴다: <b>결과 컬럼 집합의 차이</b>와 <b>view spec 이 실제로 참조하는
 * 컬럼</b>. "SELECT 절이 바뀌었나"는 쓰지 않는다 — 그 축은 양쪽으로 틀린다(자세히는
 * {@link SqlEditGrade} javadoc).
 *
 * <p>컬럼 이름 대조는 <b>대소문자 무시</b>다. Oracle 은 라벨을 대문자로 돌려주는데 저장된 컬럼
 * 메타는 소문자일 수 있어, 그대로 비교하면 모든 컬럼이 "사라졌다"로 잡힌다. 표시용 이름은
 * 새 결과의 원래 표기를 쓴다(view spec 참조 탐색이 그 표기로 이뤄져야 하므로).
 *
 * <p>rename 은 remove + add 로 나타난다 — SQL 만 보고 "이름만 바뀐 같은 컬럼"임을 알 방법이
 * 없으므로 추측하지 않고 그대로 노출한다. 어느 컬럼으로 다시 물릴지는 사용자가 고른다.
 */
public final class SqlEditImpactAnalyzer {

    private SqlEditImpactAnalyzer() {}

    /**
     * @param oldColumns      수정 전 결과 컬럼 (표시 표기 그대로)
     * @param newColumns      수정 후 결과 컬럼 (표시 표기 그대로)
     * @param templateSource  현재 view spec (VFS 직렬화 또는 단일 HTML)
     */
    public static Result analyze(List<String> oldColumns, List<String> newColumns,
                                  String templateSource) {
        Map<String, String> oldByKey = indexByLowerName(oldColumns);
        Map<String, String> newByKey = indexByLowerName(newColumns);

        List<String> removed = new ArrayList<>();
        List<String> kept = new ArrayList<>();
        for (Map.Entry<String, String> e : oldByKey.entrySet()) {
            if (newByKey.containsKey(e.getKey())) {
                // 유지된 컬럼의 표기는 새 결과 쪽을 권위로 — view spec 이 참조할 이름이 그쪽이다.
                kept.add(newByKey.get(e.getKey()));
            } else {
                removed.add(e.getValue());
            }
        }
        List<String> added = new ArrayList<>();
        for (Map.Entry<String, String> e : newByKey.entrySet()) {
            if (!oldByKey.containsKey(e.getKey())) added.add(e.getValue());
        }

        Map<String, List<ChipUsageReference>> broken =
                ChipUsageAnalyzer.findColumnReferences(templateSource, removed);

        SqlEditGrade grade;
        if (removed.isEmpty()) {
            grade = added.isEmpty() ? SqlEditGrade.IDENTICAL : SqlEditGrade.ADDED_ONLY;
        } else if (broken.isEmpty()) {
            grade = SqlEditGrade.REMOVED_UNUSED;
        } else {
            grade = SqlEditGrade.BREAKING;
        }
        return new Result(grade, removed, added, kept, broken);
    }

    /** 소문자 이름 → 표시 표기. 중복 이름은 첫 등장이 이긴다({@code SqlResult.indexOf} 와 같은 규칙). */
    private static Map<String, String> indexByLowerName(List<String> columns) {
        Map<String, String> out = new LinkedHashMap<>();
        if (columns == null) return out;
        for (String c : columns) {
            if (c == null || c.isBlank()) continue;
            out.putIfAbsent(c.toLowerCase(Locale.ROOT), c);
        }
        return out;
    }

    /**
     * @param brokenReferences 사라진 컬럼 → view spec 안 참조 위치. 참조가 없는 컬럼은 key 없음.
     */
    public record Result(SqlEditGrade grade,
                         List<String> removed,
                         List<String> added,
                         List<String> kept,
                         Map<String, List<ChipUsageReference>> brokenReferences) {
    }
}
