package com.daquv.quvi.service.checkpoint;

import com.daquv.quvi.entity.TextStoreEntityType;

/** 배포에 하나씩인 checkpoint 사슬 — 화면 번호의 접두와 저장 자리를 갖는다. */
public enum VersionChain {
    RESOURCES("r", TextStoreEntityType.RESOURCES_VERSION),
    USERS("u", TextStoreEntityType.USERS_VERSION);

    private final String prefix;
    private final TextStoreEntityType storeType;

    VersionChain(String prefix, TextStoreEntityType storeType) {
        this.prefix = prefix;
        this.storeType = storeType;
    }

    public String prefix() {
        return prefix;
    }

    TextStoreEntityType storeType() {
        return storeType;
    }
}
