package com.daquv.quvi.repository;

import com.daquv.quvi.entity.ApprovalAction;
import com.daquv.quvi.entity.ApprovalRule;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ApprovalRuleRepository extends JpaRepository<ApprovalRule, Long> {

    List<ApprovalRule> findByUniverseIdOrderByActionAsc(Long universeId);

    Optional<ApprovalRule> findByUniverseIdAndAction(Long universeId, ApprovalAction action);

    /**
     * 그 Universe·동작의 신청을 받는 일(같은 결과의 진행 중인 신청 판정과 저장)을 직렬화하는 비관적 쓰기 락. 규칙 행이 없으면 아무것도
     * 잠그지 않는다 — 규칙이 없으면 신청은 어차피 거절된다. 계약: 호출 트랜잭션의 첫 조회로만 쓴다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM ApprovalRule r WHERE r.universeId = :universeId AND r.action = :action")
    Optional<ApprovalRule> lockByUniverseIdAndAction(@Param("universeId") Long universeId,
                                                      @Param("action") ApprovalAction action);

    boolean existsByCustomRoleId(Long customRoleId);

    long countByUniverseId(Long universeId);

    void deleteByUniverseId(Long universeId);
}
