package com.daquv.quvi.entity;

import java.time.LocalDateTime;

import jakarta.persistence.*;

import lombok.*;

/**
 * Physical Column 하나를 한 Operator 의 권한으로 관측한 값. 고객 DB 의 지금 상태라 version 축이 아니고, Universe 안에서 함께 쓴다.
 *
 * <p>계약: {@code profileKey} 는 위치 column 들과 Operator 의 digest 다 — 유일성은 이것 하나로 건다(위치 column 일부가
 * DBMS 에 따라 비어 NULL 의 unique 처리가 갈린다). {@code valuesComplete} 가 true 일 때만 값 목록이 그 column 의 전부다.
 */
@Entity
@Table(name = "quvi_column_profile",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_quvi_column_profile_universe_id_profile_key",
                columnNames = {"universe_id", "profile_key"}))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ColumnProfile {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_column_profile")
    @SequenceGenerator(name = "seq_quvi_column_profile", sequenceName = "seq_quvi_column_profile", allocationSize = 1)
    private Long id;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "universe_source_id", nullable = false)
    private Long universeSourceId;

    @Column(name = "db_name")
    private String dbName;

    @Column(name = "schema_name")
    private String schemaName;

    @Column(name = "table_name", nullable = false)
    private String tableName;

    @Column(name = "column_name", nullable = false)
    private String columnName;

    @Column(name = "operator_user_id", nullable = false, length = 100)
    private String operatorUserId;

    @Column(name = "profile_key", nullable = false, length = 64)
    private String profileKey;

    @Column(name = "row_count")
    private Long rowCount;

    @Column(name = "null_count")
    private Long nullCount;

    @Column(name = "distinct_count")
    private Long distinctCount;

    @Column(name = "values_complete")
    private Boolean valuesComplete;

    @Column(name = "last_collected_at")
    private LocalDateTime lastCollectedAt;

    @Column(name = "last_collection_status", length = 20)
    private String lastCollectionStatus;

    @Column(name = "last_collection_message", length = 4000)
    private String lastCollectionMessage;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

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
