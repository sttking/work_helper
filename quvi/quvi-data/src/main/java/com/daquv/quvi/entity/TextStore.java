package com.daquv.quvi.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import org.springframework.data.domain.Persistable;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Chunked text storage row. Design intent: INSERT-only (replace-all on write
 * via delete-then-insert in {@link com.daquv.quvi.service.TextStoreService}).
 *
 * Implements {@link Persistable} with {@link #isNew()} = true so Spring Data
 * JPA's save() always routes through {@code entityManager.persist()} (INSERT)
 * instead of {@code merge()} (which issues UPDATE and fails on this entity's
 * delete-then-insert pattern with StaleObjectStateException). Composite IDs
 * are manually assigned, so Hibernate's default heuristic ("non-null ID =
 * detached, use merge") doesn't match our usage — the {@code isNew()} override
 * fixes that.
 *
 * Trade-off: callers cannot UPDATE a TextStore row via save() — that's by
 * design. All mutations go through {@link com.daquv.quvi.service.TextStoreService#write}.
 */
@Entity
@Table(name = "quvi_text_store")
@IdClass(TextStoreId.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TextStore implements Persistable<TextStoreId> {

    @Id
    @Column(name = "entity_type", length = 30, nullable = false)
    private String entityType;

    @Id
    @Column(name = "entity_id", length = 255, nullable = false)
    private String entityId;

    @Id
    @Column(name = "field_name", length = 30, nullable = false)
    private String fieldName;

    @Id
    @Column(name = "seq", nullable = false)
    private Integer seq;

    @Column(name = "content", length = 4000)
    private String content;

    @Override
    @Transient
    public TextStoreId getId() {
        return new TextStoreId(entityType, entityId, fieldName, seq);
    }

    @Override
    @Transient
    public boolean isNew() {
        return true;
    }
}
