package com.daquv.quvi.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.daquv.quvi.entity.RetrievalConfig;

@Repository
public interface RetrievalConfigRepository extends JpaRepository<RetrievalConfig, Long> {

    Optional<RetrievalConfig> findByVersionIdAndDomainAndConfigKey(
            Long versionId, String domain, String configKey);

    // version 삭제 시 app 이 version-scoped RetrievalConfig 를 명시 정리.
    // 이 관계엔 enforced DB FK 가 없어(논리 참조) 과거에도 orphan 되던 갭으로, D5("app 이 무결성 단일
    // 소유")를 완성한다. global config(version_id IS NULL)는 매칭 안 돼 보존된다.
    @Modifying
    @Query("DELETE FROM RetrievalConfig c WHERE c.versionId = :versionId")
    void deleteByVersionId(@Param("versionId") Long versionId);

    List<RetrievalConfig> findByVersionIdAndDomain(Long versionId, String domain);

    // version 복사(fork/merge/revert)용 — domain 을 가리지 않고 그 version 의 override 전부.
    // global(version_id IS NULL)은 derived query 의 `= :versionId` 에 매칭되지 않아 자연히 빠진다.
    List<RetrievalConfig> findByVersionId(Long versionId);

    @Query("SELECT c FROM RetrievalConfig c "
            + "WHERE c.versionId IS NULL AND c.domain = :domain AND c.configKey = :configKey")
    Optional<RetrievalConfig> findGlobalByDomainAndConfigKey(
            @Param("domain") String domain, @Param("configKey") String configKey);

    @Query("SELECT c FROM RetrievalConfig c "
            + "WHERE c.versionId IS NULL AND c.domain = :domain")
    List<RetrievalConfig> findGlobalByDomain(@Param("domain") String domain);
}
