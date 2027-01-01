package com.daquv.quvi.entity;

import com.daquv.quvi.service.sl.spec.FieldSpec;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.UniqueConstraint;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * SQL snippet 라이브러리. expression 은 임의의 raw SQL fragment 이며 agent prompt 에 reference
 * material 로 노출된다 — agent 는 본문(expr) 을 자기 SQL 에 inline 또는 패턴 응용으로 사용한다.
 *
 * <p><b>식별자는 {@code name}</b>이다 — version 안에서 유일하고, 편집·삭제·diff·export 가 모두 name 으로 대상을
 * 찾는다. 다른 expression·join·custom context 가 {@code [[name]]} 으로 인용하는 자리이기도 하다. 설명은 필드가
 * 아니라 expr 안의 {@code /* *}{@code /} 주석이다.
 *
 * <p>{@code expr} 은 컬럼이 아니라 text_store(EXPRESSION / expr)에 있다 — 주석이 들어가면 4000자를 넘을 수 있다.
 * repository 를 거쳐 읽으면 채워져 나오고 저장할 때 함께 쓰인다({@code ExprTextRepositoryPostProcessor}). 채워지지 않은
 * 인스턴스에서 읽으면 예외다 — 조용히 null 로 읽혀 expression 이 빠지는 쪽이 더 나쁘다.
 *
 * <p>{@code referenceable} 은 행의 컬럼이다 — 켜진 expression 은 다른 SQL 이 {@code EXPRESSION('name')} 으로 불러 쓸 수 있다.
 */
@Entity
@Table(name = "quvi_semantic_expression", uniqueConstraints =
        @UniqueConstraint(name = "uq_quvi_semantic_expression_version_id_name",
                columnNames = {"version_id", "name"}))
@IdClass(SemanticExpression.PK.class)
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SemanticExpression {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_semantic_expression")
    @SequenceGenerator(name = "seq_quvi_semantic_expression", sequenceName = "seq_quvi_semantic_expression", allocationSize = 1)
    @Column(name = "expression_id", nullable = false)
    private Long expressionId;

    @Id
    @Column(name = "version_id", nullable = false)
    private Long versionId;

    @Column(name = "name", nullable = false, length = 255)
    private String name;

    @Transient
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private final TextStoreValue<String> expr = new TextStoreValue<>(null,
            () -> "expression expr 가 채워지지 않았다 — repository 를 거쳐 읽어야 한다: " + expressionId + "@" + versionId);

    // 켜졌을 때만 TRUE 이고 아니면 NULL 이다 — 컬럼이 생기기 전의 행이 NULL 이라 꺼진 상태를 그 한 값으로 둔다.
    @Column(name = "referenceable")
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private Boolean referenceable;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    /**
     * expr FieldSpec 의 이름. apply 경로가 text_store 부수 저장을 판단할 때 이 상수를 쓴다
     * — 리터럴을 다시 적으면 FieldSpec 이름 변경 시 조용히 어긋난다 (ApplyFieldSpecUsageTest).
     */
    public static final String EXPR_FIELD = "expr";

    /** referenceable FieldSpec 이름. 값은 켜짐이면 {@code "true"}, 꺼짐이면 null. */
    public static final String REFERENCEABLE_FIELD = "referenceable";

    public static final List<FieldSpec<SemanticExpression>> VERSIONED_FIELDS = List.of(
            FieldSpec.readOnly("name", SemanticExpression::getName),
            new FieldSpec<>(EXPR_FIELD, SemanticExpression::getExpr, (e, v) -> e.setExpr(v)),
            new FieldSpec<>(REFERENCEABLE_FIELD, SemanticExpression::referenceableText,
                    (e, v) -> e.setReferenceable(Boolean.parseBoolean(v))));

    @Builder
    public SemanticExpression(Long versionId, String name, String expr, Boolean referenceable) {
        this.versionId = versionId;
        this.name = name;
        setExpr(expr);
        setReferenceable(Boolean.TRUE.equals(referenceable));
    }

    public void update(String name, String expr) {
        if (name != null) this.name = name;
        if (expr != null) setExpr(expr);
    }

    public String getExpr() {
        return expr.get();
    }

    public void setExpr(String expr) {
        this.expr.set(expr);
    }

    /** repository 계층 전용. */
    public TextStoreValue<String> exprValue() {
        return expr;
    }

    public boolean isReferenceable() {
        return Boolean.TRUE.equals(referenceable);
    }

    public void setReferenceable(boolean referenceable) {
        this.referenceable = referenceable ? Boolean.TRUE : null;
    }

    public String referenceableText() {
        return isReferenceable() ? "true" : null;
    }

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
        this.updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now();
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
        private Long expressionId;
        private Long versionId;
    }
}
