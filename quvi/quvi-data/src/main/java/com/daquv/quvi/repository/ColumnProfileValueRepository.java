package com.daquv.quvi.repository;

import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.daquv.quvi.entity.ColumnProfileValue;

public interface ColumnProfileValueRepository extends JpaRepository<ColumnProfileValue, Long> {

    List<ColumnProfileValue> findByProfileId(Long profileId);

    Page<ColumnProfileValue> findByProfileId(Long profileId, Pageable pageable);

    Page<ColumnProfileValue> findByProfileIdAndItemValueContainingIgnoreCase(Long profileId, String query,
            Pageable pageable);

    long countByProfileId(Long profileId);

    // 한 profile 이 값 수만 개다 — 파생 deleteBy 는 행마다 읽고 지워서 쓰지 않는다.
    @Modifying
    @Query("DELETE FROM ColumnProfileValue v WHERE v.profileId = :profileId")
    int deleteByProfileId(@Param("profileId") Long profileId);

    @Query("SELECT COUNT(v) FROM ColumnProfileValue v WHERE v.profileId IN "
            + "(SELECT p.id FROM ColumnProfile p WHERE p.universeId = :universeId)")
    long countByProfileUniverseId(@Param("universeId") Long universeId);

    /** 한 Universe 의 profile 들에 달린 값 전부 — profile 을 지우기 <b>전에</b> 불러야 한다(profile 이 먼저 사라지면 찾을 길이 없다). */
    @Modifying
    @Query("DELETE FROM ColumnProfileValue v WHERE v.profileId IN "
            + "(SELECT p.id FROM ColumnProfile p WHERE p.universeId = :universeId)")
    int deleteByProfileUniverseId(@Param("universeId") Long universeId);
}
