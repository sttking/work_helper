package com.daquv.quviagent.storedvalue;

import org.hibernate.type.descriptor.java.EnumJavaType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * DB 에 이름으로 저장되는 enum 의 읽기와 쓰기 — 배포하는 동안과 되돌린 뒤에는 더 새 버전이 저장한 이름을 읽게 된다. 모르는 이름은 그 enum 의
 * {@value #UNREAD} 로 읽어 그 행 하나만 모르는 것이 되고, 함께 읽는 나머지 행은 그대로 읽힌다. {@value #UNREAD} 는 저장되지 않는다 —
 * 새 버전이 적은 이름을 덮어쓰지 않게 거절한다.
 */
final class StoredEnumType<E extends Enum<E>> extends EnumJavaType<E> {

    static final String UNREAD = "UNREAD";

    private static final Logger log = LoggerFactory.getLogger(StoredEnumType.class);

    private final E unread;

    StoredEnumType(Class<E> type) {
        super(type);
        try {
            this.unread = Enum.valueOf(type, UNREAD);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(type.getName() + " is stored, so it needs the constant " + UNREAD
                    + " and every place that reads it must say what an unknown value means there", e);
        }
    }

    @Override
    public E fromName(String name) {
        if (name == null) {
            return null;
        }
        String stored = name.strip();
        for (E known : getJavaTypeClass().getEnumConstants()) {
            if (known != unread && known.name().equals(stored)) {
                return known;
            }
        }
        log.debug("[stored-value] {} 의 모르는 값 — 더 새 버전이 저장했다: {}", getJavaTypeClass().getSimpleName(), stored);
        return unread;
    }

    @Override
    public String toName(E value) {
        if (value == unread && value != null) {
            throw new IllegalStateException("a " + getJavaTypeClass().getSimpleName()
                    + " this version does not know is neither stored nor looked up");
        }
        return super.toName(value);
    }
}
