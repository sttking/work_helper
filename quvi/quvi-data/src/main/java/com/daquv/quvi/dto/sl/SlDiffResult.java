package com.daquv.quvi.dto.sl;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Objects;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SlDiffResult {
    private DiffSummary summary;
    private List<DiffEntry> entries;
    /**
     * Branch 와 견준 diff 가 뺀 제품 소유 항목의 키. 빼기 전에 열린 PR 의 선택이 그 키를 들고 있어 merge 의 실재
     * 대조만 이것을 본다 — 표시·적용에는 쓰지 않는다.
     */
    @JsonIgnore
    @Builder.Default
    private List<String> productOwnedKeys = List.of();
    /**
     * merge 가 받지 않아 뺀 항목(Tool Tuning)의 키. 뺀 항목을 고른 PR 선택이 merge 의 실재 대조에서 "사라진 변경"으로
     * 거부되지 않게 하는 용도다 — 표시·적용에는 쓰지 않는다.
     */
    @JsonIgnore
    @Builder.Default
    private List<String> unmergeableKeys = List.of();
    /**
     * 빈 database·schema 를 null 로 두었는지 빈 글로 두었는지만 달라 뺀 semantic table 의 키. 빼기 전에 열린 PR 의 선택이 그
     * 키를 들고 있어 merge 의 실재 대조만 이것을 본다 — 표시·적용에는 쓰지 않는다.
     */
    @JsonIgnore
    @Builder.Default
    private List<String> blankAddressKeys = List.of();

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DiffSummary {
        private int added;
        private int modified;
        private int deleted;

        public static DiffSummary of(List<DiffEntry> entries) {
            DiffSummary summary = new DiffSummary();
            for (DiffEntry e : entries) {
                switch (e.getStatus()) {
                    case ADDED -> summary.added++;
                    case MODIFIED -> summary.modified++;
                    case DELETED -> summary.deleted++;
                }
            }
            return summary;
        }
    }

    @Data
    @Builder(toBuilder = true)
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class DiffEntry {
        private DiffCategory category;
        private String name;
        private String description;
        private String entryKey;
        private DiffStatus status;
        private List<FieldChange> changes;
        /**
         * 이 항목이 사는 소스({@code quvi_universe_source} binding). semantic table·semantic column·rls 만 채운다 —
         * {@code name} 만으로는 소스가 여럿인 Universe 에서 지목이 안 된다. 나머지 카테고리는 null.
         *
         * <p>{@code name} 을 한정하지 않고 따로 싣는 이유: {@code name} 은 병합 영향 계산이 물리
         * 테이블명·컬럼명으로 읽는 값이라 라벨 형식을 바꿀 수 없다.
         */
        private Long sourceId;
        /**
         * 그 테이블의 database·schema — semantic table·semantic column·rls 만 채운다. 빈 값은 소스의 기본값으로 채우고 소문자로
         * 눕힌 비교용 값이라 저장·표시하지 않는다. schema 만 바꾼 편집(MODIFIED)은 바꾸기 전 쪽 값을 든다 —
         * 적용 대상 version 에서 그 semantic table 을 찾는 좌표다.
         */
        private String dbName;
        private String schemaName;

        /** 같은 물리 테이블에 딸린 항목인가 — 소스와 database·schema 가 같다. 이름은 호출자가 본다. */
        public boolean sameTableAs(DiffEntry other) {
            return Objects.equals(sourceId, other.sourceId)
                    && Objects.equals(dbName, other.dbName)
                    && Objects.equals(schemaName, other.schemaName);
        }

        /** 그 필드의 바뀐 뒤 값. null 은 "바뀌지 않음" 과 "비움" 둘 다라, 가르려면 {@link #changesField} 를 본다. */
        public String newValueOf(String field) {
            if (changes == null) return null;
            for (FieldChange c : changes) {
                if (field.equals(c.getField())) return c.getNewValue();
            }
            return null;
        }

        /** 그 필드가 이 항목의 변경에 있는가 — 있으면 바뀐 뒤 값이 null 이어도 그 필드를 비우는 변경이다. */
        public boolean changesField(String field) {
            if (changes == null) return false;
            for (FieldChange c : changes) {
                if (field.equals(c.getField())) return true;
            }
            return false;
        }
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class FieldChange {
        private String field;
        private String oldValue;
        private String newValue;
        private List<LineDiff> lineDiff;  // multi-line content일 때만 채움 (prompt content, tool parameters 등)
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LineDiff {
        private LineDiffType type;
        private String text;
    }
}
