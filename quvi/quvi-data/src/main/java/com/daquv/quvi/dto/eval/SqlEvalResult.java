package com.daquv.quvi.dto.eval;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class SqlEvalResult {
    private Verdict verdict;
    /**
     * 판정 보조 — GRAIN_MISMATCH 면 방향({@link Verdict.GrainDirection} 이름), RANGE_WIDER 면 범위가 걸린
     * 컬럼, UNDECIDABLE 이면 roll-up 이 성립하지 않은 이유들({@link UndecidableReason#join} 형태 — 종류를
     * 달고 " / " 로 이음). 그 외 null.
     */
    private String verdictDetail;
    private String reason;
    /** 실패 분류 (pass 면 null). */
    private Category category;
    private int goldRowCount;
    private int predRowCount;
    private List<ColumnMatch> columnMatches;
    /** 비교 전에 두 결과에 적용된 정규화(무손실)의 한 줄 설명들. 없으면 빈 리스트. */
    private List<String> normalizations = new ArrayList<>();
    /** 사유가 인용할 수 있는 칸들 — 원본이라 밖으로 내지 않는다. 채점이 끝난 자리에서 Masking 재료로만 쓴다. */
    @JsonIgnore
    @ToString.Exclude
    private final List<QuotedCell> quotedCells = new ArrayList<>();

    /** result 축 실패 분류. */
    public enum Category {
        ROW_COUNT,        // 행 수 불일치
        BOTH_EMPTY,       // gold 결과가 비어있음 (pred 가 비었든 아니든)
        PRED_COLUMN_EXCESS, // pred 컬럼 수 초과
        COLUMN_MATCH,     // 컬럼(값) 매칭 실패
        ROW_MATCH,        // 컬럼은 다 맞는데 행 대응이 어긋남 — 축을 가로질러 값이 뒤바뀜
        GRAIN_MISMATCH,   // roll-up 하면 맞음 — 묶음 단위만 다름
        RANGE_WIDER,      // gold 범위로 자르면 맞음 — pred 가 조회 범위를 넓힘
        UNDECIDABLE       // roll-up 이 성립하지 않음
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ColumnMatch {
        private String goldColumn;
        private String predColumn;
        private boolean matched;
        /** 매칭 실패 시 서로 다른 값 쌍 샘플 (최대 N개). matched=true 면 null. */
        private List<ValueMismatch> sampleMismatches;
        /**
         * 왜 안 맞았는지 한 줄 — 누락 / 컬럼 순서 / 행 순서 / 값 다름(유형별 건수·예시).
         * 칼럼 데이터 불일치로 분류된 컬럼은 reason 에도 같은 문장이 들어간다. matched=true 면 null.
         */
        private String detail;

        public ColumnMatch(String goldColumn, String predColumn, boolean matched) {
            this(goldColumn, predColumn, matched, null, null);
        }

        public ColumnMatch(String goldColumn, String predColumn, boolean matched,
                           List<ValueMismatch> sampleMismatches) {
            this(goldColumn, predColumn, matched, sampleMismatches, null);
        }
    }

    /** 컬럼 매칭 실패 시 gold↔pred 다른 값 한 쌍. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ValueMismatch {
        private Object gold;
        private Object pred;
    }

    /**
     * 비교가 실제로 견준 값 하나와 그것이 나온 열. 값은 정규화·roll-up 을 거쳐 두 결과 표 어디에도 없는 글자일 수 있다.
     *
     * @param goldColumns gold 결과의 열 자리들 — 하나라도 가려지는 열이면 이 값도 가린다
     * @param predColumns pred 결과의 열 자리들 — 위와 같다
     */
    public record QuotedCell(Object value, Set<Integer> goldColumns, Set<Integer> predColumns) {
    }

    // 저장하지 않고 verdict 에서 계산한다 — 따로 두면 isPass() 와 verdict 가 갈라질 수 있다.
    // JSON 의 "pass" 는 web_quvi 가 읽으므로 내보내기만 한다.
    @JsonProperty(value = "pass", access = JsonProperty.Access.READ_ONLY)
    public boolean isPass() {
        return verdict == Verdict.PASS;
    }

    private SqlEvalResult(Verdict verdict, String verdictDetail, String reason, Category category,
                          int goldRowCount, int predRowCount, List<ColumnMatch> matches) {
        this(verdict, verdictDetail, reason, category, goldRowCount, predRowCount,
                matches == null ? new ArrayList<>() : matches, new ArrayList<>());
    }

    public static SqlEvalResult pass(int goldRowCount, int predRowCount) {
        return pass(goldRowCount, predRowCount, new ArrayList<>());
    }

    public static SqlEvalResult pass(int goldRowCount, int predRowCount, List<ColumnMatch> matches) {
        return new SqlEvalResult(Verdict.PASS, null, null, null, goldRowCount, predRowCount, matches);
    }

    public static SqlEvalResult fail(Category category, String reason, int goldRowCount, int predRowCount) {
        return fail(category, reason, goldRowCount, predRowCount, new ArrayList<>());
    }

    public static SqlEvalResult fail(Category category, String reason, int goldRowCount, int predRowCount,
                                     List<ColumnMatch> matches) {
        return new SqlEvalResult(Verdict.FAIL, null, reason, category, goldRowCount, predRowCount, matches);
    }

    public static SqlEvalResult grainMismatch(Verdict.GrainDirection direction, String reason,
                                              int goldRowCount, int predRowCount, List<ColumnMatch> matches) {
        return new SqlEvalResult(Verdict.GRAIN_MISMATCH, direction.name(), reason, Category.GRAIN_MISMATCH,
                goldRowCount, predRowCount, matches);
    }

    /** @param column 범위가 걸린 컬럼 — {@code verdictDetail} 로 실린다 */
    public static SqlEvalResult rangeWider(String column, String reason,
                                           int goldRowCount, int predRowCount, List<ColumnMatch> matches) {
        return new SqlEvalResult(Verdict.RANGE_WIDER, column, reason, Category.RANGE_WIDER,
                goldRowCount, predRowCount, matches);
    }

    public static SqlEvalResult undecidable(List<UndecidableReason> reasons, String reason,
                                            int goldRowCount, int predRowCount) {
        return new SqlEvalResult(Verdict.UNDECIDABLE, UndecidableReason.join(reasons), reason,
                Category.UNDECIDABLE, goldRowCount, predRowCount, new ArrayList<>());
    }

    /** 정규화 설명을 덧붙인 사본 — 판정은 그대로다. */
    public SqlEvalResult withNormalizations(List<String> notes) {
        if (notes == null || notes.isEmpty()) return this;
        SqlEvalResult out = new SqlEvalResult(verdict, verdictDetail, reason, category,
                goldRowCount, predRowCount, columnMatches, new ArrayList<>(notes));
        return out.quoting(quotedCells);
    }

    /** 사유가 인용한 칸을 바꿔 싣고 자신을 돌려준다. */
    public SqlEvalResult quoting(List<QuotedCell> cells) {
        List<QuotedCell> next = List.copyOf(cells);
        quotedCells.clear();
        quotedCells.addAll(next);
        return this;
    }
}
