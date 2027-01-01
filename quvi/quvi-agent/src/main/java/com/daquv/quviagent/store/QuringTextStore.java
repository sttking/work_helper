package com.daquv.quviagent.store;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 긴 글의 한 조각 — UTF-8 4000바이트 이하. */
@Entity
@Table(name = "quring_text_store")
@IdClass(QuringTextStoreId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuringTextStore {

    @Id
    @Column(name = "entity_type", length = 32, nullable = false)
    private String entityType;

    @Id
    @Column(name = "entity_id", length = 128, nullable = false)
    private String entityId;

    @Id
    @Column(name = "field_name", length = 64, nullable = false)
    private String fieldName;

    @Id
    @Column(name = "seq", nullable = false)
    private int seq;

    @Column(name = "content", length = 4000, nullable = false)
    private String content;

    QuringTextStore(String entityType, String entityId, String fieldName, int seq, String content) {
        this.entityType = entityType;
        this.entityId = entityId;
        this.fieldName = fieldName;
        this.seq = seq;
        this.content = content;
    }
}
