package com.daquv.quvi.service.agent;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — node override 의 칸은 어느 하나만 채워도 "override 가 있다" 다. 칸 목록은 손으로 나열돼 있어,
 * 늘어난 칸이 거기 빠지면 그 칸만 채운 저장이 "override 없음" 으로 읽혀 조용히 버려진다 — 칸을 class 에서 직접 훑으므로
 * 새 칸이 생기면 여기서 깨진다.
 */
class NodeOverrideEveryFieldCountsTest {

    // 빈 목록·빈 Map 도 값이다(residentTools 의 "전부 Deferred") — false 와 같이 null 과 갈려야 한다.
    private static final Map<Class<?>, Object> ONE_VALUE = Map.of(
            String.class, "x",
            Integer.class, 2,
            Double.class, 0.5,
            Long.class, 7L,
            Boolean.class, false,
            List.class, List.of(),
            Map.class, Map.of("low", "low"));

    @Test
    void anyOneFieldAloneCountsAsAnOverride() throws Exception {
        List<Field> fields = overrideFields();
        assertThat(fields).as("훑을 칸이 있어야 한다").isNotEmpty();

        for (Field field : fields) {
            assertThat(ONE_VALUE).as("%s 의 타입 %s 에 넣을 값을 ONE_VALUE 에 더한다",
                    field.getName(), field.getType().getSimpleName()).containsKey(field.getType());
            NodeOverride o = new NodeOverride();
            field.setAccessible(true);
            field.set(o, ONE_VALUE.get(field.getType()));

            assertThat(o.hasAnyNodeOverride()).as(field.getName() + " 하나만 채운 override").isTrue();
        }
    }

    private static List<Field> overrideFields() {
        List<Field> fields = new ArrayList<>();
        for (Class<?> c = NodeOverride.class; c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers()) && !f.isSynthetic()) {
                    fields.add(f);
                }
            }
        }
        return fields;
    }
}
