package com.daquv.quvi.repository;

import java.util.List;
import java.util.Optional;

import java.time.LocalDateTime;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.TrainingRunStatus;
import com.daquv.quvi.entity.DecisionTrainingRun;
import com.daquv.quvi.entity.NodeType;

public interface DecisionTrainingRunRepository extends JpaRepository<DecisionTrainingRun, Long> {

    List<DecisionTrainingRun> findByUniverseIdAndNodeTypeOrderByIdDesc(Long universeId, NodeType nodeType);

    Optional<DecisionTrainingRun> findByIdAndUniverseId(Long id, Long universeId);

    List<DecisionTrainingRun> findByStatus(TrainingRunStatus status);

    boolean existsByUniverseIdAndNodeTypeAndStatus(Long universeId, NodeType nodeType, TrainingRunStatus status);

    List<DecisionTrainingRun> findByUniverseId(Long universeId);

    long countByUniverseId(Long universeId);

    // 끝맺음은 아직 RUNNING 일 때만 한다 — 그새 끊긴 것으로 처리된 run 을 DONE 으로 되살리지 않는다. 바로 뒤에 같은 transaction 이
    // run 들의 상태를 다시 읽어 가중치를 고르므로, 읽힌 옛 상태가 남지 않게 비운다
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update DecisionTrainingRun r set r.status = :to, r.heldOutCount = :heldOut, r.error = :error,"
            + " r.finishedAt = :at where r.id = :id and r.status = com.daquv.quvi.entity.TrainingRunStatus.RUNNING")
    int finishIfRunning(@Param("id") Long id, @Param("to") TrainingRunStatus to, @Param("heldOut") int heldOut,
                        @Param("error") String error, @Param("at") LocalDateTime at);

    // Training Run 은 transaction 밖(executor)에서 돈다 — 스스로 열지 않으면 update 가 거부된다
    @Transactional
    @Modifying
    @Query("update DecisionTrainingRun r set r.heartbeatAt = :at where r.id = :id")
    int heartbeat(@Param("id") Long id, @Param("at") LocalDateTime at);
}
