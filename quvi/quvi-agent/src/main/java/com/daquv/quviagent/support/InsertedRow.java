package com.daquv.quviagent.support;

import org.springframework.data.domain.Persistable;

import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Transient;

/**
 * 앱이 키를 짓는 줄 — 새로 만든 것의 {@code save} 는 INSERT 다. 키가 있는 새 entity 를 Spring Data 는 merge(SELECT 뒤 UPDATE)로
 * 다루므로, 다른 인스턴스가 먼저 넣은 같은 키의 줄을 덮는다. 기본 키가 "하나만" 을 가르는 표(쓴 code·배포 비밀·IdP 묶음·계정)는
 * 그 판정을 잃는다.
 */
@MappedSuperclass
public abstract class InsertedRow<ID> implements Persistable<ID> {

    @Transient
    private boolean fresh = true;

    @Override
    public boolean isNew() {
        return fresh;
    }

    @PostLoad
    @PostPersist
    void markStored() {
        fresh = false;
    }
}
