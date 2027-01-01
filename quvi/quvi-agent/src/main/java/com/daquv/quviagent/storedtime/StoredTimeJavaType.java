package com.daquv.quviagent.storedtime;

import java.sql.Timestamp;
import java.time.LocalDateTime;

import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.LocalDateTimeJavaType;

/**
 * 엔티티와 질의의 {@code LocalDateTime} 을 {@link StoredTimeBasis} 대로 저장한다. Hibernate 의 것은 JVM 시간대를 거쳐, 배포의
 * {@code TZ} 를 바꾸면 저장된 시각이 모두 틀어졌다.
 *
 * <p>트랩: {@code hibernate.jdbc.time_zone} 이 UTC 라야 Timestamp 의 순간이 그대로 벽시계로 적힌다.
 * {@code java_time_use_direct_jdbc} 로는 같은 일을 하지 못한다 — 시각을 {@code current_timestamp} 와 견주는 HQL 을 Hibernate 가 거절한다.
 */
class StoredTimeJavaType extends LocalDateTimeJavaType {

    private transient volatile StoredTimeBasis basis;

    StoredTimeJavaType(StoredTimeBasis basis) {
        this.basis = basis;
    }

    StoredTimeBasis basis() {
        return basis;
    }

    /** 나가 있는 DB 접속이 없을 때만 부른다 — 한 문장의 인자가 두 기준으로 섞여 적히지 않게. */
    void switchTo(StoredTimeBasis next) {
        this.basis = next;
    }

    @Override
    public <X> X unwrap(LocalDateTime value, Class<X> type, WrapperOptions options) {
        if (value != null && Timestamp.class.isAssignableFrom(type)) {
            return type.cast(Timestamp.from(value.atZone(basis.zone()).toInstant()));
        }
        return super.unwrap(value, type, options);
    }

    @Override
    public <X> LocalDateTime wrap(X value, WrapperOptions options) {
        if (value instanceof Timestamp stored) {
            return LocalDateTime.ofInstant(stored.toInstant(), basis.zone());
        }
        return super.wrap(value, options);
    }
}
