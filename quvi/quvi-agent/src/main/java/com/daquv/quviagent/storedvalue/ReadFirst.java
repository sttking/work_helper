package com.daquv.quviagent.storedvalue;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 이 배포는 읽기만 하는 저장 값 — 앞 버전이 {@code UNREAD} 로 읽어서는 안 되는 새 값에 붙인다. 붙어 있는 동안 저장하면 거절된다.
 * 읽을 줄 아는 버전이 배포된 다음 배포에서 뗀다.
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface ReadFirst {
}
