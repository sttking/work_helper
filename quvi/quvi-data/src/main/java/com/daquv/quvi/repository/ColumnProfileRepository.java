package com.daquv.quvi.repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.ColumnProfile;

public interface ColumnProfileRepository extends JpaRepository<ColumnProfile, Long> {

    Optional<ColumnProfile> findByUniverseIdAndProfileKey(Long universeId, String profileKey);

    List<ColumnProfile> findByUniverseIdAndProfileKeyIn(Long universeId, Collection<String> profileKeys);

    List<ColumnProfile> findByUniverseId(Long universeId);

    long countByUniverseId(Long universeId);

    @Modifying
    @Query("DELETE FROM ColumnProfile p WHERE p.universeId = :universeId")
    int deleteByUniverseId(@Param("universeId") Long universeId);

    /**
     * 자동 수집 한 회차를 잡는다 — 읽은 마지막 수집 시각이 그대로일 때만 지금으로 옮긴다. 1 이면 이 호출이 잡았다.
     * 두 instance 가 같은 회차를 보면 한쪽만 1 을 받는다.
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE ColumnProfile p SET p.lastCollectedAt = :now WHERE p.id = :id AND p.lastCollectedAt = :seen")
    int claimAfter(@Param("id") Long id, @Param("seen") LocalDateTime seen, @Param("now") LocalDateTime now);

    /** {@link #claimAfter} 의 한 번도 수집하지 않은 profile 판. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE ColumnProfile p SET p.lastCollectedAt = :now WHERE p.id = :id AND p.lastCollectedAt IS NULL")
    int claimFirst(@Param("id") Long id, @Param("now") LocalDateTime now);
}
