package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * Semantic Table 한 개의 Semantic Table Owner 한 사람. Semantic Table 은 version 마다 복사되는 행이라 version 을
 * 가로질러 같은 Semantic Table 을 가리키는 물리 테이블 {@code (universeSourceId, dbName, schemaName, tableName)} 으로 잡는다.
 * 빈 dbName·schemaName 은 그 소스의 기본값이다 — 같은 테이블인지는 {@code SemanticTablePhysicalTables} 로 견준다.
 */
@Entity
@Table(name = "quvi_sl_table_owner")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SlTableOwner {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_sl_model_owner")
    @SequenceGenerator(name = "seq_quvi_sl_model_owner", sequenceName = "seq_quvi_sl_model_owner",
            allocationSize = 1)
    @Column(name = "sl_table_owner_id", nullable = false)
    private Long slTableOwnerId;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "universe_source_id", nullable = false)
    private Long universeSourceId;

    @Column(name = "db_name", length = 255)
    private String dbName;

    @Column(name = "schema_name", length = 255)
    private String schemaName;

    @Column(name = "table_name", nullable = false, length = 255)
    private String tableName;

    @Column(name = "user_id", nullable = false, length = 100)
    private String userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "owner_kind_cd", nullable = false, length = 20)
    private SlOwnerKind kind;

    @Column(name = "created_by", nullable = false, length = 100)
    private String createdBy;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Builder
    public SlTableOwner(Long universeId, Long universeSourceId, String dbName, String schemaName, String tableName,
                        String userId, SlOwnerKind kind, String createdBy) {
        this.universeId = universeId;
        this.universeSourceId = universeSourceId;
        this.dbName = dbName;
        this.schemaName = schemaName;
        this.tableName = tableName;
        this.userId = userId;
        this.kind = kind;
        this.createdBy = createdBy;
        this.createdAt = LocalDateTime.now();
    }
}
