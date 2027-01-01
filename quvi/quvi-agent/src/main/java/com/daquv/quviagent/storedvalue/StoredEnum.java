package com.daquv.quviagent.storedvalue;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 이름으로 저장되지만 entity 의 칸은 글자열이거나 JSON 안인 enum — {@code @Enumerated} 칸의 enum 과 같은 규칙을 받는다(DL-I23):
 * {@code UNREAD} 를 두고, {@link StoredValues} 로 읽고 쓰며, 새 값에는 옛 버전이 어떻게 되는지 적는다.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface StoredEnum {
}
