package com.daquv.quvi.repository;

import com.daquv.quvi.entity.ApprovalAction;
import com.daquv.quvi.entity.ApprovalRequest;
import com.daquv.quvi.entity.ApprovalSource;
import com.daquv.quvi.entity.ApprovalState;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ApprovalRequestRepository extends JpaRepository<ApprovalRequest, Long> {

    /** 결정·취소·거둠이 같은 신청에 겹치지 않게 잠근다. 계약: 호출 트랜잭션 안에서만 의미가 있다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM ApprovalRequest r WHERE r.approvalRequestId = :id")
    Optional<ApprovalRequest> lockById(@Param("id") Long id);

    Page<ApprovalRequest> findByRequesterUserIdOrderByApprovalRequestIdDesc(String requesterUserId, Pageable pageable);

    List<ApprovalRequest> findByRequesterUserId(String requesterUserId);

    boolean existsByRequesterUserId(String requesterUserId);

    Optional<ApprovalRequest> findFirstByRequesterUserIdAndWorkflowIdAndItemIndexAndActionOrderByApprovalRequestIdDesc(
            String requesterUserId, String workflowId, int itemIndex, ApprovalAction action);

    /** 같은 결과로 아직 살아 있는 신청 — 기다림이 한도 안인 PENDING 과 끝이 지나지 않은 APPROVED. */
    @Query("SELECT r FROM ApprovalRequest r WHERE r.requesterUserId = :userId AND r.workflowId = :workflowId"
            + " AND r.itemIndex = :itemIndex AND r.action = :action"
            + " AND ((r.state = :pending AND r.createdAt > :pendingCutoff)"
            + " OR (r.state = :approved AND r.permitUntil > :now))")
    List<ApprovalRequest> findLiveForResult(@Param("userId") String userId, @Param("workflowId") String workflowId,
                                            @Param("itemIndex") int itemIndex, @Param("action") ApprovalAction action,
                                            @Param("pending") ApprovalState pending,
                                            @Param("approved") ApprovalState approved,
                                            @Param("pendingCutoff") LocalDateTime pendingCutoff,
                                            @Param("now") LocalDateTime now);

    /** 끝이 지나지 않은 Permit — 읽는 쪽이 시계를 건네 판정한다. */
    @Query("SELECT r FROM ApprovalRequest r WHERE r.requesterUserId = :userId AND r.workflowId = :workflowId"
            + " AND r.itemIndex = :itemIndex AND r.action = :action AND r.state = :approved"
            + " AND r.permitUntil > :now ORDER BY r.approvalRequestId DESC")
    List<ApprovalRequest> findLivePermits(@Param("userId") String userId, @Param("workflowId") String workflowId,
                                          @Param("itemIndex") int itemIndex, @Param("action") ApprovalAction action,
                                          @Param("approved") ApprovalState approved, @Param("now") LocalDateTime now);

    /**
     * 결정할 사람이 볼 신청 — 기다림이 한도 안인 PENDING 과, 끝이 지나지 않아 거둘 수 있는 APPROVED. 결정할 수 있는 동작·신청자가
     * 아닌 사람은 부르는 쪽이 {@code actions}·{@code decider} 로 좁힌다.
     */
    @Query(value = "SELECT r FROM ApprovalRequest r WHERE r.universeId = :universeId AND r.source = :source"
            + " AND r.action IN :actions AND r.requesterUserId <> :decider"
            + " AND ((r.state = :pending AND r.createdAt > :pendingCutoff)"
            + " OR (r.state = :approved AND r.permitUntil > :now)) ORDER BY r.approvalRequestId DESC",
            countQuery = "SELECT COUNT(r) FROM ApprovalRequest r WHERE r.universeId = :universeId"
                    + " AND r.source = :source AND r.action IN :actions AND r.requesterUserId <> :decider"
                    + " AND ((r.state = :pending AND r.createdAt > :pendingCutoff)"
                    + " OR (r.state = :approved AND r.permitUntil > :now))")
    Page<ApprovalRequest> findDecidable(@Param("universeId") Long universeId, @Param("pending") ApprovalState pending,
                                        @Param("approved") ApprovalState approved,
                                        @Param("source") ApprovalSource source,
                                        @Param("actions") Collection<ApprovalAction> actions,
                                        @Param("decider") String decider,
                                        @Param("pendingCutoff") LocalDateTime pendingCutoff,
                                        @Param("now") LocalDateTime now, Pageable pageable);

    /** 결정을 기다리는 것만 센다 — 거둘 수 있는 APPROVED 는 "결정할 일" 로 세지 않는다. */
    @Query("SELECT COUNT(r) FROM ApprovalRequest r WHERE r.universeId = :universeId AND r.source = :source"
            + " AND r.action IN :actions AND r.requesterUserId <> :decider AND r.state = :pending"
            + " AND r.createdAt > :pendingCutoff")
    long countDecidablePending(@Param("universeId") Long universeId, @Param("pending") ApprovalState pending,
                               @Param("source") ApprovalSource source,
                               @Param("actions") Collection<ApprovalAction> actions,
                               @Param("decider") String decider, @Param("pendingCutoff") LocalDateTime pendingCutoff);

    @Query("SELECT r FROM ApprovalRequest r WHERE r.state = :pending AND r.source = :source"
            + " AND r.createdAt > :pendingCutoff ORDER BY r.approvalRequestId ASC")
    List<ApprovalRequest> findPendingBySource(@Param("pending") ApprovalState pending,
                                              @Param("source") ApprovalSource source,
                                              @Param("pendingCutoff") LocalDateTime pendingCutoff);

    @Query("SELECT r.approvalRequestId FROM ApprovalRequest r WHERE r.universeId = :universeId")
    List<Long> findIdsByUniverseId(@Param("universeId") Long universeId);

    long countByUniverseId(Long universeId);

    void deleteByUniverseId(Long universeId);

    void deleteByRequesterUserId(String requesterUserId);
}
