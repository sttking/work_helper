package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.PrePersist;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 권한 셰이핑 규칙(행·열·물리 주소) — 규칙 1개 = 1행. 한 semantic table 에 여러 행이 붙을 수 있고,
 * 각 행은 셰이핑 자리({@code ruleType})·적용 의무({@code enforcement})·표현({@code expression}) 세
 * 축으로 분리된다. 권한 셰이핑이 manifest 의 {@code semantic_tables[].access_rules} 리스트
 * ({@code [{type, enforcement, expression}, ...]})로 읽어 SQL 을 셰이핑한다.
 *
 * <ul>
 *   <li>{@code ruleType=WHERE}: {@code expression} 은 WHERE 키워드 없는 자유형 조건문. 그 테이블
 *       참조를 술어가 적용된 인라인 뷰({@code (SELECT * FROM t WHERE 술어) AS t})로 치환한다 —
 *       쿼리 본문의 WHERE 는 건드리지 않는다. (예: {@code emp_no = {{emp_no}}})</li>
 *   <li>{@code ruleType=RELATION}: {@code expression} 은 쉼표 구분 view 파라미터 ({@code {{a}}, {{b}}}).
 *       semantic table 참조를 {@code table(p1, p2)} 함수형으로 재작성. 항상 mandatory.</li>
 *   <li>{@code ruleType=COLUMN}: {@code condition} 이 있으면 {@code expression} 은 <b>막을 열</b>의 쉼표 목록이고,
 *       조건이 참이 아닌 요청자의 인라인 뷰에서 그 열이 빠진다. 없으면 옛 모양 — {@code expression} 은
 *       보이는 열의 투영 목록({@code {{cols}}} / {@code asset_code, status})이다. 항상 mandatory.</li>
 * </ul>
 *
 * <p>{@code expression} 안의 {@code {{변수}}} placeholder 는 이번 요청이 그 이름의 속성을 실어 왔으면
 * quvi-data 가, 아니면 PROXY DbSource 에서 고객 proxy 가, 그것도 아니면 운영자가 박은 리터럴이 메운다 —
 * 어느 경우에도 quvi-data 는 값을 <b>판정</b>하지 않는다. 편집은 semantic table 단위
 * full-replace(기존 행 삭제 후 신규 삽입)이므로 행은 immutable 이다.
 *
 * <p>version 스코프는 {@code tableId}(version 별 semantic table row) + {@code versionId} 로 자연 분리된다.
 */
@Entity
@Table(name = "quvi_semantic_rls")
@IdClass(SemanticAccessRule.PK.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SemanticAccessRule {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_semantic_rls")
    @SequenceGenerator(name = "seq_quvi_semantic_rls", sequenceName = "seq_quvi_semantic_rls", allocationSize = 1)
    @Column(name = "rls_id", nullable = false)
    private Long accessRuleId;

    @Column(name = "table_id", nullable = false)
    private Long tableId;

    @Id
    @Column(name = "version_id", nullable = false)
    private Long versionId;

    /** 셰이핑 자리 — WHERE 술어 / RELATION 관계형 형태. */
    @Enumerated(EnumType.STRING)
    @Column(name = "rule_type", nullable = false, length = 20)
    private AccessRuleType ruleType;

    /** 적용 의무 — MANDATORY(fail-closed) / BEST_EFFORT(fail-open). */
    @Enumerated(EnumType.STRING)
    @Column(name = "enforcement", nullable = false, length = 20)
    private AccessRuleEnforcement enforcement;

    /** 조건 표현 — WHERE 조건문 또는 RELATION view 파라미터 ({@code {{변수}}}/리터럴 혼합 가능). */
    @Column(name = "expression", nullable = false, length = 4000)
    private String expression;

    /**
     * COLUMN 규칙에서만 쓴다 — 막은 열을 볼 사람의 Request Attribute 조건. DENY 의 {@code expression} 과 같은
     * 문법이다. null 이면 그 COLUMN 규칙은 옛 모양(보이는 열 목록)이다.
     */
    @Column(name = "rule_condition", length = 4000)
    private String condition;

    /**
     * 사용자에게 보일 설명 — 이 규칙이 걸린 답의 「적용된 권한」 칸에 조건식 대신 실린다. null 허용:
     * 비면 화면은 Semantic Table 이름과 규칙 종류만 보인다. 조건식은 사용자에게 나가지 않으므로 이 칸이 유일한 문장이다.
     */
    @Column(name = "description", length = 500)
    private String description;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Builder
    public SemanticAccessRule(Long tableId, Long versionId, AccessRuleType ruleType,
                       AccessRuleEnforcement enforcement, String expression, String condition,
                       String description) {
        this.tableId = tableId;
        this.versionId = versionId;
        this.ruleType = ruleType;
        // RELATION 은 물리 주소라, COLUMN 은 생략하면 제한 컬럼이 그대로 나가므로, DENY 는 못 걸면
        // 그냥 열리므로 — 셋 다 구조적으로 항상 mandatory 다(근거는 서로 다르다). 저장 시 강제 보정.
        this.enforcement = (ruleType == AccessRuleType.RELATION || ruleType == AccessRuleType.COLUMN
                || ruleType == AccessRuleType.DENY)
                ? AccessRuleEnforcement.MANDATORY : enforcement;
        this.expression = expression;
        this.condition = ruleType == AccessRuleType.COLUMN ? condition : null;
        this.description = description;
    }

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
    }

    /**
     * 논리 id 는 version 안에서만 유일하다 — version 복사가 같은 값을 그대로 옮기기 때문이다.
     * 행을 지목하려면 언제나 두 값이 함께 필요하다.
     */
    @NoArgsConstructor
    @AllArgsConstructor
    @Getter
    @EqualsAndHashCode
    public static class PK implements Serializable {
        private Long accessRuleId;
        private Long versionId;
    }
}
