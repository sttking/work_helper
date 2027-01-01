package com.daquv.quvi.repository;

import com.daquv.quvi.entity.Detection;
import com.daquv.quvi.entity.AnomalyRuleType;
import com.daquv.quvi.entity.AnomalySeverity;
import com.daquv.quvi.entity.DetectionStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface DetectionRepository extends JpaRepository<Detection, Long> {

    Optional<Detection> findByDetectionIdAndUniverseId(Long detectionId, Long universeId);

    /** 이미 만든 탐지의 키 — 다음 점검이 같은 탐지를 다시 만들지 않게. */
    @Query("SELECT a.dedupKey FROM Detection a WHERE a.universeId = :universeId AND a.dedupKey IN :keys")
    List<String> findExistingKeys(@Param("universeId") Long universeId, @Param("keys") Collection<String> keys);

    /** 이미 만든 탐지 — 다음 점검이 그 수와 등급을 이어 고친다. */
    @Query("SELECT a FROM Detection a WHERE a.universeId = :universeId AND a.dedupKey IN :keys")
    List<Detection> findByDedupKeys(@Param("universeId") Long universeId, @Param("keys") Collection<String> keys);

    // 점검이 쓰는 두 칸만 쓴다 — 읽어 둔 엔티티를 통째로 save 하면 그 사이 운영자가 바꾼 상태·검토가 옛 값으로 되돌아간다.
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Detection a SET a.severity = :severity, a.reason = :reason WHERE a.detectionId = :detectionId")
    int updateSeverityAndReason(@Param("detectionId") Long detectionId, @Param("severity") AnomalySeverity severity,
                                @Param("reason") String reason);

    // 사용자·갈래 거르기는 읽은 뒤 service 가 한다 — null 을 bind 한 조건절은 PostgreSQL 이 타입을 추정하지 못한다.
    @Query("SELECT a FROM Detection a WHERE a.universeId = :universeId"
            + " AND a.occurredAt >= :from AND a.occurredAt < :to"
            + " ORDER BY a.occurredAt DESC, a.detectionId DESC")
    List<Detection> inRange(@Param("universeId") Long universeId, @Param("from") LocalDateTime from,
                            @Param("to") LocalDateTime to, Pageable pageable);

    // 사용자·규칙 유형은 조회 안에서 거른다 — 쪽(상한)을 자른 뒤에 거르면 오래된 일치가 조용히 빠진다. null 바인드(IS NULL 분기)는 DBMS 마다
    // 형 추론이 달라 쓰지 않고 조건마다 따로 둔다.
    @Query("SELECT a FROM Detection a WHERE a.universeId = :universeId"
            + " AND a.occurredAt >= :from AND a.occurredAt < :to AND a.userId = :userId"
            + " ORDER BY a.occurredAt DESC, a.detectionId DESC")
    List<Detection> inRangeByUser(@Param("universeId") Long universeId, @Param("from") LocalDateTime from,
                                  @Param("to") LocalDateTime to, @Param("userId") String userId, Pageable pageable);

    @Query("SELECT a FROM Detection a WHERE a.universeId = :universeId"
            + " AND a.occurredAt >= :from AND a.occurredAt < :to AND a.ruleType = :ruleType"
            + " ORDER BY a.occurredAt DESC, a.detectionId DESC")
    List<Detection> inRangeByType(@Param("universeId") Long universeId, @Param("from") LocalDateTime from,
                                  @Param("to") LocalDateTime to, @Param("ruleType") AnomalyRuleType ruleType,
                                  Pageable pageable);

    @Query("SELECT a FROM Detection a WHERE a.universeId = :universeId"
            + " AND a.occurredAt >= :from AND a.occurredAt < :to AND a.userId = :userId AND a.ruleType = :ruleType"
            + " ORDER BY a.occurredAt DESC, a.detectionId DESC")
    List<Detection> inRangeByUserAndType(@Param("universeId") Long universeId, @Param("from") LocalDateTime from,
                                         @Param("to") LocalDateTime to, @Param("userId") String userId,
                                         @Param("ruleType") AnomalyRuleType ruleType, Pageable pageable);

    // 요약은 쪽(상한)을 두지 않고 DB 에서 센다 — [사용자, 규칙 유형, 상태, 수]. 조건 구성은 위 조회와 같다.
    @Query("SELECT a.userId, a.ruleType, a.status, COUNT(a) FROM Detection a WHERE a.universeId = :universeId"
            + " AND a.occurredAt >= :from AND a.occurredAt < :to"
            + " GROUP BY a.userId, a.ruleType, a.status")
    List<Object[]> countInRange(@Param("universeId") Long universeId, @Param("from") LocalDateTime from,
                                @Param("to") LocalDateTime to);

    @Query("SELECT a.userId, a.ruleType, a.status, COUNT(a) FROM Detection a WHERE a.universeId = :universeId"
            + " AND a.occurredAt >= :from AND a.occurredAt < :to AND a.userId = :userId"
            + " GROUP BY a.userId, a.ruleType, a.status")
    List<Object[]> countInRangeByUser(@Param("universeId") Long universeId, @Param("from") LocalDateTime from,
                                      @Param("to") LocalDateTime to, @Param("userId") String userId);

    @Query("SELECT a.userId, a.ruleType, a.status, COUNT(a) FROM Detection a WHERE a.universeId = :universeId"
            + " AND a.occurredAt >= :from AND a.occurredAt < :to AND a.ruleType = :ruleType"
            + " GROUP BY a.userId, a.ruleType, a.status")
    List<Object[]> countInRangeByType(@Param("universeId") Long universeId, @Param("from") LocalDateTime from,
                                      @Param("to") LocalDateTime to, @Param("ruleType") AnomalyRuleType ruleType);

    @Query("SELECT a.userId, a.ruleType, a.status, COUNT(a) FROM Detection a WHERE a.universeId = :universeId"
            + " AND a.occurredAt >= :from AND a.occurredAt < :to AND a.userId = :userId AND a.ruleType = :ruleType"
            + " GROUP BY a.userId, a.ruleType, a.status")
    List<Object[]> countInRangeByUserAndType(@Param("universeId") Long universeId, @Param("from") LocalDateTime from,
                                             @Param("to") LocalDateTime to, @Param("userId") String userId,
                                             @Param("ruleType") AnomalyRuleType ruleType);

    long countByUniverseId(Long universeId);

    long countByUniverseIdAndStatusAndUserIdNot(Long universeId, DetectionStatus status, String userId);

    @Transactional
    @Modifying
    @Query("DELETE FROM Detection a WHERE a.universeId = :universeId")
    int deleteByUniverseId(@Param("universeId") Long universeId);
}
