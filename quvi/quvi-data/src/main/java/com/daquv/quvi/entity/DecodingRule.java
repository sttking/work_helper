package com.daquv.quvi.entity;

import java.time.LocalDateTime;

import jakarta.persistence.*;

import lombok.*;

import com.daquv.quvi.entity.converter.NodeTypeConverter;

/**
 * Decoding Rule 하나 — 사람이 쓰는 정의라 version 마다 자기 행을 갖는다. (versionId, nodeType, kind, site, targetKey) 가
 * 자연키. target 은 Physical Column 의 위치 다섯이고, 그것을 싣는 semantic column 은 읽을 때마다 그 version 에서 찾는다.
 * 종류마다 다른 설정은 {@link DecodingRuleParam} 이다.
 */
@Entity
@Table(name = "quvi_decoding_rule",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_quvi_decoding_rule_version_id_node_type_kind_site_target_key",
                columnNames = {"version_id", "node_type", "kind", "site", "target_key"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class DecodingRule {

    /** 그 자리의 모든 column 인 규칙의 {@link #targetKey} — 그 규칙은 위치 다섯이 모두 null 이다. */
    public static final String ANY_TARGET = "*";

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_decoding_rule")
    @SequenceGenerator(name = "seq_quvi_decoding_rule", sequenceName = "seq_quvi_decoding_rule", allocationSize = 1)
    private Long id;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "version_id", nullable = false)
    private Long versionId;

    @Column(name = "node_type", nullable = false, length = 50)
    @Convert(converter = NodeTypeConverter.class)
    private NodeType nodeType;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 30)
    private DecodingRuleKind kind;

    @Enumerated(EnumType.STRING)
    @Column(name = "site", nullable = false, length = 30)
    private DecodingSite site;

    /** {@link UniverseSource} id — {@link SemanticTable#getUniverseSourceId()} 와 같은 축. */
    @Column(name = "target_source_id")
    private Long targetSourceId;

    @Column(name = "target_db_name")
    private String targetDbName;

    @Column(name = "target_schema_name")
    private String targetSchemaName;

    @Column(name = "target_table_name")
    private String targetTableName;

    @Column(name = "target_column_name")
    private String targetColumnName;

    /** {@link #ANY_TARGET} 이거나 위치 다섯의 digest — unique 키는 NULL 이 들 수 있는 다섯 대신 이것에 건다. */
    @Column(name = "target_key", nullable = false, length = 64)
    private String targetKey;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "description", length = 1000)
    private String description;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    public boolean isAnyTarget() {
        return ANY_TARGET.equals(targetKey);
    }

    /** 계약: {@code targetKey} 는 나머지 다섯에서 낸 값이어야 한다 — 어긋나면 자연키가 다른 column 을 가리킨다. */
    public void retarget(Long sourceId, String dbName, String schemaName, String tableName, String columnName,
                         String targetKey) {
        this.targetSourceId = sourceId;
        this.targetDbName = dbName;
        this.targetSchemaName = schemaName;
        this.targetTableName = tableName;
        this.targetColumnName = columnName;
        this.targetKey = targetKey;
    }

    public void replace(boolean enabled, String description) {
        this.enabled = enabled;
        this.description = description;
    }

    @PrePersist
    protected void onCreate() {
        this.createdAt = LocalDateTime.now();
        this.updatedAt = this.createdAt;
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now();
    }
}
