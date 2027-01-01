package com.daquv.quvi.entity;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 사람이나 agent 가 한 version 위에서 쓴 Document 의 name·description. 있으면 그 version 에서 Document Indexer 가 쓴
 * 항목을 이긴다.
 *
 * <p>{@code baseHash} 는 이 항목을 쓸 때의 본문 checksum 이다. 관측한 checksum 이 이것과 다르면 항목이 drift 한 것이고,
 * 다시 쓰거나 되돌리기 전까지 그대로 둔다 — 기계가 사람이 쓴 것을 덮지 않는다.
 */
@Entity
@Table(name = "quvi_written_document_entry",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_quvi_written_document_entry_version_id_document_id",
                columnNames = {"version_id", "document_id"}))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DocumentEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_document_entry")
    @SequenceGenerator(name = "seq_quvi_document_entry", sequenceName = "seq_quvi_document_entry", allocationSize = 1)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "universe_id", nullable = false)
    private Long universeId;

    @Column(name = "version_id", nullable = false)
    private Long versionId;

    @Column(name = "document_id", nullable = false)
    private Long documentId;

    @Column(name = "name", nullable = false, length = Document.MAX_NAME)
    private String name;

    @Column(name = "description", length = Document.MAX_DESCRIPTION)
    private String description;

    /** null 이면 쓸 때 본문을 아직 읽지 못했다 — drift 를 판정하지 않는다. */
    @Column(name = "base_hash", length = 64)
    private String baseHash;

    @Column(name = "written_by", length = 100)
    private String writtenBy;

    @Column(name = "created_at", nullable = false, updatable = false)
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

    /** 본문이 이 항목을 쓴 뒤 바뀌었는가. */
    public boolean driftedFrom(Document document) {
        return baseHash != null && document.getRawHash() != null && !baseHash.equals(document.getRawHash());
    }
}
