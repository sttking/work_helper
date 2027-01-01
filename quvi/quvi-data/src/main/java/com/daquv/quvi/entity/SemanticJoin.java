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
 * Semantic Table 사이의 권장 join — FROM 절 뒤에 그대로 붙는 join 절 SQL fragment 한 줄과 그 이름. 식별자는 {@code name}
 * 이고(version 안에서 유일), 설명은 필드가 아니라 expr 안 {@code /* *}{@code /} 주석이다. {@code expr} 은 컬럼이
 * 아니라 text_store(JOIN / expr)에 있다 — {@link SemanticExpression} 과 같은 규칙이다.
 */
@Entity
@Table(name = "quvi_semantic_join", uniqueConstraints =
        @UniqueConstraint(name = "uq_quvi_semantic_join_version_id_name",
                columnNames = {"version_id", "name"}))
@IdClass(SemanticJoin.PK.class)
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SemanticJoin {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_semantic_join")
    @SequenceGenerator(name = "seq_quvi_semantic_join", sequenceName = "seq_quvi_semantic_join", allocationSize = 1)
    @Column(name = "join_id", nullable = false)
    private Long joinId;

    @Id
    @Column(name = "version_id", nullable = false)
    private Long versionId;

    @Column(name = "name", nullable = false, length = 255)
    private String name;

    @Transient
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private final TextStoreValue<String> expr = new TextStoreValue<>(null,
            () -> "join expr 가 채워지지 않았다 — repository 를 거쳐 읽어야 한다: " + joinId + "@" + versionId);

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    public static final String EXPR_FIELD = "expr";

    public static final List<FieldSpec<SemanticJoin>> VERSIONED_FIELDS = List.of(
            FieldSpec.readOnly("name", SemanticJoin::getName),
            new FieldSpec<>(EXPR_FIELD, SemanticJoin::getExpr, (e, v) -> e.setExpr(v)));

    @Builder
    public SemanticJoin(Long versionId, String name, String expr) {
        this.versionId = versionId;
        this.name = name;
        setExpr(expr);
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
        private Long joinId;
        private Long versionId;
    }
}
