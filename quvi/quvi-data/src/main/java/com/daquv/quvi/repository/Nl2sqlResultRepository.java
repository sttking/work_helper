package com.daquv.quvi.repository;

import com.daquv.quvi.entity.Nl2sqlResult;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface Nl2sqlResultRepository extends JpaRepository<Nl2sqlResult, String> {

    Optional<Nl2sqlResult> findByWorkflowId(String workflowId);

    // 봉인 표시는 올리기만 한다. flush 를 먼저 하는 것은 같은 트랜잭션에서 막 세운 행에도 닿게 하려는 것이다.
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Nl2sqlResult r SET r.sealed = TRUE WHERE r.workflowId = :workflowId")
    int markSealed(@Param("workflowId") String workflowId);

    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Nl2sqlResult r SET r.sealedForUsers = TRUE WHERE r.workflowId = :workflowId")
    int markSealedForUsers(@Param("workflowId") String workflowId);

    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Nl2sqlResult r SET r.sealedForOperators = TRUE WHERE r.workflowId = :workflowId")
    int markSealedForOperators(@Param("workflowId") String workflowId);

    boolean existsByWorkflowIdAndSealedTrue(String workflowId);

    boolean existsByWorkflowIdAndSealedForUsersTrue(String workflowId);

    boolean existsByWorkflowIdAndSealedForOperatorsTrue(String workflowId);

    @Query("SELECT r.workflowId FROM Nl2sqlResult r WHERE r.createdAt < :before"
            + " AND NOT EXISTS (SELECT 1 FROM Workflow w WHERE w.workflowId = r.workflowId)")
    List<String> findOrphanWorkflowIds(@Param("before") LocalDateTime before, Pageable pageable);

    @Transactional
    @Modifying
    @Query("DELETE FROM Nl2sqlResult r WHERE r.workflowId IN :workflowIds")
    int deleteByWorkflowIdIn(@Param("workflowIds") List<String> workflowIds);
}
