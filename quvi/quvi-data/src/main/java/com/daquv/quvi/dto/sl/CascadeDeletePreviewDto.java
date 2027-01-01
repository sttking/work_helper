package com.daquv.quvi.dto.sl;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CascadeDeletePreviewDto {
    private boolean hasDependencies;
    private List<DependentEntity> expressions;
    private List<DependentEntity> joins;
    /**
     * 대상을 {@code [[...]]} 로 인용한 설명. rename 이면 인용이 새 이름으로 다시 쓰이고, 삭제·숨김이면 고치지
     * 않고 남는다(남은 인용은 점검 패널이 잡는다). 항목의 {@code kind} 가 설명이 붙은 자리다.
     */
    private List<DependentEntity> descriptions;
    /**
     * rename 과 질의 표면에서 내리기가 한 update 에 온 미리보기에서만 채운다(그 밖에는 null) — rename 이 새 이름으로
     * 다시 쓸 설명이고, 그때 {@code descriptions} 는 고치지 않고 남는 나머지다. 한 목록에 섞으면 확인창이 다시 쓸
     * 인용까지 "그대로 남는다" 고 말한다.
     */
    private List<DependentEntity> rewrittenDescriptions;
    /**
     * 질의 표면에서 내려가는 열을 쓰는 Access Rule — 지우거나 고치지 않는다. 내린 뒤 그 규칙은 고칠 때까지 결함이라
     * mandatory·열 제한이면 그 table 의 질의가 거부되고 best_effort 면 그 규칙만 건너뛰인다. rename 의 citation 다시 쓰기와
     * 섞이지 않게 {@code descriptions} 와 따로 둔다.
     */
    private List<AffectedAccessRule> accessRules;
    /**
     * 참조를 분석하지 못했는데 본문이 대상 이름을 담은 expression·join — cascade 는 지우지도 고치지도 않는다. 대상을
     * 참조하는지 알 수 없어 운영자가 보고 직접 고쳐야 한다. 항목의 {@code kind} 는 EXPRESSION·JOIN.
     */
    private List<DependentEntity> unanalyzed;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class AffectedAccessRule {
        private Long id;
        /** {@code where} · {@code column} */
        private String type;
        /** {@code mandatory} · {@code best_effort} */
        private String enforcement;
        private String expression;
        private String description;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DependentEntity {
        /** {@code descriptions}·{@code unanalyzed} 항목에만 — TABLE·COLUMN·EXPRESSION·JOIN. */
        private String kind;
        private Long id;
        private String name;
        private String description;

        public DependentEntity(Long id, String name, String description) {
            this(null, id, name, description);
        }
    }
}
