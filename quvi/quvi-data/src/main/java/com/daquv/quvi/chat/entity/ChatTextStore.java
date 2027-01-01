package com.daquv.quvi.chat.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.domain.Persistable;

/**
 * 브라우저 채널의 긴 텍스트 분할 저장. 코어의 text store 와 같은 형태지만 테이블이 따로다 —
 * 이 모듈은 통째로 걷어낼 수 있어야 하고, 섞으면 그 경계가 사라진다.
 *
 * <p>함정: 언제나 새 행이다({@link #isNew()} = true). 키를 직접 지정하는 엔티티라 그대로 두면 save 가 merge 로 가서
 * 조각마다 SELECT 를 먼저 보낸다. 대신 save 로 기존 행을 고칠 수 없다 — 쓰기는 지우고 새로 넣는 것뿐이다.
 */
@Entity(name = "QuviChatTextStore")
@Table(name = "quvi_chat_text_store")
@IdClass(ChatTextStoreId.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ChatTextStore implements Persistable<ChatTextStoreId> {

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
    public ChatTextStoreId getId() {
        return new ChatTextStoreId(entityType, entityId, fieldName, seq);
    }

    @Override
    @Transient
    public boolean isNew() {
        return true;
    }
}
