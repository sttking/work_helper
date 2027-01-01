package com.daquv.quviagent.storedtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import org.hibernate.annotations.JavaType;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.daquv.quviagent.support.QuviDataWallClock;

import jakarta.persistence.Convert;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Transient;
import jakarta.persistence.metamodel.ManagedType;

/**
 * invariant — 엔티티의 시각 칸은 모두 {@code LocalDateTime} 이고, DB 의 표시를 따르거나, quvi-data 의 벽시계 또는 DB 의 시계로 적힌다. 다른 형의 칸은
 * JVM 시간대를 거쳐 저장될 수 있다.
 *
 * Rule: DL-I26
 */
@SpringBootTest
class EveryStoredTimeFollowsTheMarkTest {

    @Autowired
    private EntityManagerFactory entities;

    @Test
    void everyTimeColumnFollowsTheMarkOrQuviDatasClock() {
        List<String> astray = new ArrayList<>();
        int marked = 0;
        for (ManagedType<?> type : entities.getMetamodel().getManagedTypes()) {
            for (Field field : type.getJavaType().getDeclaredFields()) {
                if (field.isAnnotationPresent(Transient.class) || !Temporal.class.isAssignableFrom(field.getType())
                        && !Date.class.isAssignableFrom(field.getType())) {
                    continue;
                }
                Convert convert = field.getAnnotation(Convert.class);
                JavaType own = field.getAnnotation(JavaType.class);
                if (field.getType() == LocalDateTime.class && convert == null) {
                    if (own == null) {
                        marked++;
                    } else if (own.value() != DatabaseClock.class) {
                        astray.add(type.getJavaType().getSimpleName() + "." + field.getName());
                    }
                } else if (field.getType() != LocalDateTime.class || convert.converter() != QuviDataWallClock.class) {
                    astray.add(type.getJavaType().getSimpleName() + "." + field.getName());
                }
            }
        }

        assertThat(marked).isGreaterThan(100);
        assertThat(astray).isEmpty();
        assertThat(entities.unwrap(SessionFactoryImplementor.class).getTypeConfiguration().getJavaTypeRegistry()
                .getDescriptor(LocalDateTime.class)).as("변환기 없는 시각 칸이 쓰는 형").isInstanceOf(StoredTimeJavaType.class);
    }
}
