package com.daquv.quvi.repository;

import com.daquv.quvi.entity.QueryGuardConnectionSetting;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/**
 * DbSource 별 Query Guard 설정 오버라이드 조회. PK 가 곧 {@code db_connection_id} 라 {@code findById} 가
 * 그대로 DbSource 조회다 — 별도 finder 불필요.
 */
@Repository
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public interface QueryGuardConnectionSettingRepository extends JpaRepository<QueryGuardConnectionSetting, Long> {
}
