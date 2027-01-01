package com.daquv.quviagent.storedvalue;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 글자열 칸이나 JSON 에 이름으로 저장된 enum 을 읽고 쓴다 — {@code valueOf} 는 모르는 이름 하나에 함께 읽던 모두를 실패시킨다. */
public final class StoredValues {

    private static final Map<Class<?>, StoredEnumType<?>> TYPES = new ConcurrentHashMap<>();

    private StoredValues() {
    }

    /** 이 버전이 모르는 이름이면 그 enum 의 {@code UNREAD}, null 이면 null. */
    public static <E extends Enum<E>> E read(Class<E> type, String stored) {
        return typeOf(type).fromName(stored);
    }

    /** 저장할 이름 — {@code UNREAD} 와 {@link ReadFirst} 는 거절한다. */
    public static <E extends Enum<E>> String write(E value) {
        StoredEnums.refuseReadFirst(new Object[] {value});
        return value == null ? null : typeOf(value.getDeclaringClass()).toName(value);
    }

    @SuppressWarnings("unchecked")
    private static <E extends Enum<E>> StoredEnumType<E> typeOf(Class<E> type) {
        return (StoredEnumType<E>) TYPES.computeIfAbsent(type, t -> new StoredEnumType<>(type));
    }
}
