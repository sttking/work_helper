package com.daquv.quvi.config.bootstrap;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.QueryGuardSql;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — schema 는 기능의 켜짐과 무관하게 전량이다. 기능 flag 는 동작을 끄지 table 을
 * 스키마 검증에서 빼지 않는다.
 *
 * <p>여기서 잠그는 주장: {@code quvi.query-guard.enabled} 가 꺼진 기본 설정에서도 Query Guard entity 는 persistence
 * metamodel 에 등록돼 있다.
 */
class QueryGuardEntitiesAreRegisteredRegardlessOfFlagTest extends BaseIntegrationTest {

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Test
    @DisplayName("quvi.query-guard.enabled 기본(false)에서도 Query Guard entity 가 metamodel 에 등록된다")
    void queryGuardEntity_isRegistered_whenFlagIsOff() {
        assertThat(entityManagerFactory.getMetamodel().getEntities())
                .anyMatch(entity -> entity.getJavaType().equals(QueryGuardSql.class));
    }
}
