package com.daquv.quvi.entity;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * 엔티티가 컬럼 대신 text_store 에 두는 값 하나 — repository 를 거쳐 채워지고, 저장소와 다를 때만 쓰인다.
 * 채워지지 않은 채 읽으면 예외다 — 조용히 비어 읽혀 값이 빠지는 쪽이 더 나쁘다.
 * {@link #set} 과 {@link #get} 밖의 전이는 repository 계층({@code ExprTextRepositoryPostProcessor}) 전용이다.
 */
public final class TextStoreValue<T> {

    private final Supplier<String> notLoaded;
    private T value;
    private boolean loaded;
    /** 저장소와 마지막으로 맞춘 값. */
    private T persisted;

    /**
     * @param absent 저장소에 행이 없을 때의 값 — 새 인스턴스는 저장소에 아직 아무것도 없는 것으로 본다
     * @param notLoaded 채워지지 않은 채 읽었을 때의 예외 문구. 읽을 때 부르므로 엔티티 id 를 담아도 된다
     */
    public TextStoreValue(T absent, Supplier<String> notLoaded) {
        this.persisted = absent;
        this.notLoaded = notLoaded;
    }

    public T get() {
        if (!loaded) {
            throw new IllegalStateException(notLoaded.get());
        }
        return value;
    }

    public void set(T value) {
        this.value = value;
        this.loaded = true;
    }

    public boolean loaded() {
        return loaded;
    }

    /** 저장소에서 읽은 값을 채운다. */
    public void hydrated(T stored) {
        this.value = stored;
        this.loaded = true;
        this.persisted = stored;
    }

    public boolean dirty() {
        return loaded && !Objects.equals(value, persisted);
    }

    /** 저장소에 쓴 뒤 호출한다. */
    public void written() {
        this.persisted = this.value;
    }
}
