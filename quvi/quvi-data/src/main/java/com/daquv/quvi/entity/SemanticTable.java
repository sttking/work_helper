package com.daquv.quvi.entity;

import com.daquv.quvi.service.sl.spec.FieldSpec;
import com.fasterxml.jackson.annotation.JsonIgnore;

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

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

@Entity
// 물리 유일성((소스, database, schema, table))은 DB 제약이 아니라 app 이 진다 — 빈 schema·database 가
// 소스의 기본값이라 DB 는 같은 테이블을 다른 행으로 본다. SemanticTablePhysicalTables 참조.
@Table(name = "quvi_semantic_table", uniqueConstraints = {
        @UniqueConstraint(name = "uq_quvi_semantic_table_version_id_name",
                columnNames = {"version_id", "name"})})
@IdClass(SemanticTable.PK.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SemanticTable {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_semantic_model")
    @SequenceGenerator(name = "seq_quvi_semantic_model", sequenceName = "seq_quvi_semantic_model", allocationSize = 1)
    @Column(name = "table_id", nullable = false)
    private Long tableId;

    @Id
    @Column(name = "version_id", nullable = false)
    private Long versionId;

    @Column(name = "name", nullable = false)
    private String name;

    /**
     * 이 semantic table 이 가리키는 물리 테이블이 사는 소스 — {@code quvi_universe_source} 의 binding 이다.
     * DbSource 를 직접 들지 않는 이유: semantic table 은 version 을 타고 Universe 에 속하는데, binding 을 가리키면
     * 그 Universe 가 안 묶은 소스를 가리키는 상태가 구조적으로 생기지 않는다.
     *
     * <p>anchor 가 아니라 좌표다 — semantic table 의 anchor 는 {@code versionId} 이고 삭제도 version 을 타고
     * 돈다({@code SlVersionDeletionService}).
     */
    @Column(name = "universe_source_id", nullable = false)
    private Long universeSourceId;

    @Column(name = "db_name")
    private String dbName;

    @Column(name = "schema_name")
    private String schemaName;

    @Column(name = "description", length = 4000)
    private String description;

    @Column(name = "table_name", nullable = false)
    private String tableName;

    // 실 저장은 text_store(TableSourceCommentHelper). JPA 로 읽은 행에서는 늘 null 이고, diff 를 내는
    // 쪽이 attachSourceComments 로 채운다 — 그래서 apply 뒤에 null 이 아니면 diff 가 실어 온 값이다.
    @Transient
    @JsonIgnore
    private String sourceComments;

    // DDL 로 만든 semantic table 이 import-from-db 의 확인을 받기 전이다 — physical 축을 DB 가 아니라 DDL 에서 받았다는 표시라
    // version 축을 타고, main 에는 오르지 않는다. 켜졌을 때만 TRUE 이고 아니면 NULL 이다 — 컬럼이 생기기 전의 행이 NULL 이라
    // 확인된 상태를 그 한 값으로 둔다.
    @Column(name = "unverified")
    @Getter(AccessLevel.NONE)
    private Boolean unverified;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    public static final String SOURCE_COMMENTS_FIELD = "sourceComments";

    public static final String NAME_FIELD = "name";

    public static final String UNVERIFIED_FIELD = "unverified";

    public static final FieldSpec<SemanticTable> DB_NAME_FIELD =
            new FieldSpec<>("dbName", SemanticTable::getDbName, (e, v) -> e.dbName = v);

    public static final FieldSpec<SemanticTable> SCHEMA_NAME_FIELD =
            new FieldSpec<>("schemaName", SemanticTable::getSchemaName, (e, v) -> e.schemaName = v);

    public static final List<FieldSpec<SemanticTable>> VERSIONED_FIELDS = List.of(
            new FieldSpec<>("description", SemanticTable::getDescription, (e, v) -> e.description = v),
            new FieldSpec<>(NAME_FIELD, SemanticTable::getName, (e, v) -> e.name = v),
            // tableName 은 diff identity (물리 키의 일부). rename 은 diff 단계에서
            // 자동으로 DELETED+ADDED 로 분해되므로 MODIFIED 케이스에서 tableName 변경은 발생하지 않는다.
            // writable 유지하는 이유: ADDED 케이스에서 빌더 기본값을 덮어쓰는 데 필요.
            new FieldSpec<>("tableName", SemanticTable::getTableName, (e, v) -> e.tableName = v),
            // schema/db: 물리 주소의 나머지 절반. version 축에서 빠져 있으면 Branch 에서 생기거나 바뀐 semantic table 이
            // merge 로 새 main 에 들어올 때 tableName 만 실려 schema 가 null 로 떨어지고, 런타임은 조용히
            // 그 semantic table 이 가리키는 소스의 기본 스키마로 해석한다(SlVersionSerializer). 동명 테이블이 있으면
            // 에러도 없이 다른 테이블을 답한다.
            DB_NAME_FIELD,
            SCHEMA_NAME_FIELD,
            new FieldSpec<>(SOURCE_COMMENTS_FIELD, SemanticTable::getSourceComments, (e, v) -> e.sourceComments = v),
            new FieldSpec<>(UNVERIFIED_FIELD, e -> e.isUnverified() ? "true" : null,
                    (e, v) -> e.unverified = "true".equals(v) ? Boolean.TRUE : null));

    @Builder
    public SemanticTable(Long versionId, Long universeSourceId, String name, String description,
                              String dbName, String schemaName, String tableName) {
        this.versionId = versionId;
        this.universeSourceId = universeSourceId;
        this.name = name;
        this.description = description;
        this.dbName = dbName;
        this.schemaName = schemaName;
        this.tableName = tableName;
    }

    public void update(String name, String description,
                       String dbName, String schemaName, String tableName) {
        if (name != null) this.name = name;
        if (description != null) this.description = description;
        if (dbName != null) this.dbName = dbName;
        if (schemaName != null) this.schemaName = schemaName;
        if (tableName != null) this.tableName = tableName;
    }

    public void clearDescription() {
        this.description = null;
    }

    public void attachSourceComments(String sourceComments) {
        this.sourceComments = sourceComments;
    }

    public boolean isUnverified() {
        return Boolean.TRUE.equals(unverified);
    }

    public void markUnverified() {
        this.unverified = Boolean.TRUE;
    }

    public void clearUnverified() {
        this.unverified = null;
    }

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
        this.updatedAt = LocalDateTime.now();
        fillDerivedName();
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now();
        fillDerivedName();
    }

    public String getName() {
        if (name != null && !name.isBlank()) return name;
        return (tableName != null && !tableName.isBlank()) ? tableName : name;
    }

    private void fillDerivedName() {
        if (name != null && !name.isBlank()) return;
        if (tableName != null && !tableName.isBlank()) {
            this.name = tableName;
        }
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
        private Long tableId;
        private Long versionId;
    }
}
