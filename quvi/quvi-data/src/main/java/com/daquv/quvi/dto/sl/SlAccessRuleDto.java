package com.daquv.quvi.dto.sl;

import com.daquv.quvi.entity.AccessRuleEnforcement;
import com.daquv.quvi.entity.AccessRuleType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Access Rule(행/열) 설정 DTO — semantic table 당 규칙 리스트 read/save 에 사용. 편집은 semantic table 단위
 * full-replace 다(전체 규칙 리스트로 교체).
 *
 * <p>각 {@link Rule} 은 세 축으로 분리된다:
 * <ul>
 *   <li>{@code type}: {@link AccessRuleType} 의 {@link AccessRuleType#token() token}. 비어 있으면 where,
 *       모르는 값은 거부.</li>
 *   <li>{@code enforcement}: {@link AccessRuleEnforcement} 의 {@link AccessRuleEnforcement#token() token}.
 *       relation·column·deny 는 이 값과 무관하게 항상 mandatory.</li>
 *   <li>{@code expression}: WHERE 조건문 / 쉼표 구분 컬럼 목록 / view 파라미터({@code {{a}}, {{b}}}) /
 *       DENY 에선 Request Attribute 조건(컬럼을 쓸 수 없다). {{변수}}/리터럴 혼합 가능.</li>
 *   <li>{@code condition}: COLUMN 에서만 — 있으면 {@code expression} 이 막을 열이고 이 조건이 참인 사람만
 *       그 열을 본다. 없으면 {@code expression} 은 보이는 열 목록이다.</li>
 * </ul>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SlAccessRuleDto {

    private Long tableId;
    private List<Rule> rules;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class Rule {
        private String type;
        private String enforcement;
        private String expression;
        private String condition;
        private String description;
    }
}
