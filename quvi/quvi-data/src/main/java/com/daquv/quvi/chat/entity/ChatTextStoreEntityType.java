package com.daquv.quvi.chat.entity;

/**
 * 브라우저 채널 text store 의 {@code entity_type} 값 — 이름이 그대로 컬럼 값이다.
 */
public enum ChatTextStoreEntityType {
    MESSAGE,
    VOC;

    public String code() {
        return name();
    }
}
