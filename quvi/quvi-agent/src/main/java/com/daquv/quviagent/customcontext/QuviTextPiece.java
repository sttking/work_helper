package com.daquv.quviagent.customcontext;

import org.springframework.data.domain.Persistable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * quvi-data 의 긴 글 표의 한 조각 — UTF-8 4000바이트 이하. quring 은 사람 소유 memory·skill 의 본문과 그 사람의 commit 만 여기에 쓴다.
 * 쓰기는 지우고 새로 넣기뿐이다(quvi-data 와 같다) — 고쳐 쓰는 UPDATE 는 없다.
 */
@Entity
@Table(name = "quvi_text_store")
@IdClass(QuviTextPieceId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class QuviTextPiece implements Persistable<QuviTextPieceId> {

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

    QuviTextPiece(String entityType, String entityId, String fieldName, int seq, String content) {
        this.entityType = entityType;
        this.entityId = entityId;
        this.fieldName = fieldName;
        this.seq = seq;
        this.content = content;
    }

    @Override
    @Transient
    public QuviTextPieceId getId() {
        return new QuviTextPieceId(entityType, entityId, fieldName, seq);
    }

    // 늘 INSERT 다 — 키가 정해진 새 조각을 merge 로 다루면 방금 지운 같은 키의 낡은 사본 위로 간다.
    @Override
    @Transient
    public boolean isNew() {
        return true;
    }
}
