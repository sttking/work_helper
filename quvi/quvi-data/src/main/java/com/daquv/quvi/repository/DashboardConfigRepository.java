package com.daquv.quvi.repository;

import com.daquv.quvi.entity.DashboardConfig;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface DashboardConfigRepository extends JpaRepository<DashboardConfig, Long> {

    Optional<DashboardConfig> findByUserIdAndUniverseId(String userId, Long universeId);

    void deleteByUserIdAndUniverseId(String userId, Long universeId);

    // 계정 삭제용 — Universe 를 가리지 않는다.
    void deleteByUserId(String userId);

    // 보고서 삭제 시 app 이 자식(dashboard_config)을 명시 정리 (DB FK cascade 의존 금지).
    void deleteByReportId(Long reportId);
}
