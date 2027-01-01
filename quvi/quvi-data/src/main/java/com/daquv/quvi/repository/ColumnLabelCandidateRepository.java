package com.daquv.quvi.repository;

import com.daquv.quvi.entity.ColumnLabelCandidate;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 라벨 게이트 후보 저장소. 새로 쓰는 곳은 없고, 남은 행은 Universe 해체가 지운다.
 */
@Repository
public interface ColumnLabelCandidateRepository extends JpaRepository<ColumnLabelCandidate, Long> {

    /** Universe 해체용. */
    List<ColumnLabelCandidate> findByUniverseId(Long universeId);

    long countByUniverseId(Long universeId);
}
