package com.daquv.quvi.repository;

import com.daquv.quvi.entity.ColumnLabelEvidence;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/**
 * 라벨 게이트 증거 저장소. 새로 쓰는 곳은 없고, 남은 행은 Universe 해체가 지운다.
 */
@Repository
public interface ColumnLabelEvidenceRepository extends JpaRepository<ColumnLabelEvidence, Long> {

    @Query("SELECT COUNT(e) FROM ColumnLabelEvidence e WHERE e.candidateId IN "
            + "(SELECT c.id FROM ColumnLabelCandidate c WHERE c.universeId = :universeId)")
    long countByCandidateUniverseId(@Param("universeId") Long universeId);

    /** 한 Universe 의 후보들에 달린 증거 전부 — 후보를 지우기 <b>전에</b> 불러야 한다(후보가 먼저 사라지면 찾을 길이 없다). */
    @Modifying
    @Query("DELETE FROM ColumnLabelEvidence e WHERE e.candidateId IN "
            + "(SELECT c.id FROM ColumnLabelCandidate c WHERE c.universeId = :universeId)")
    int deleteByCandidateUniverseId(@Param("universeId") Long universeId);
}
