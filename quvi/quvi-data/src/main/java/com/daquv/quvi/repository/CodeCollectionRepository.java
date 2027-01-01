package com.daquv.quvi.repository;

import com.daquv.quvi.entity.CodeCollection;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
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
public interface CodeCollectionRepository extends JpaRepository<CodeCollection, Long> {

    Optional<CodeCollection> findByUniverseIdAndQueryFingerprint(Long universeId, String queryFingerprint);

    /** 계약: {@code fingerprints} 는 IN 리스트로 전개되므로 호출자가 청크(≤500)로 잘라 넘긴다. */
    List<CodeCollection> findByUniverseIdAndQueryFingerprintIn(Long universeId, Collection<String> fingerprints);

    List<CodeCollection> findByUniverseId(Long universeId);

    /**
     * 그 수집 한 벌의 값 교체(지우고 채우기)를 instance 를 넘어 줄 세우는 비관적 쓰기 락 — 다른 수집 한 벌은 막지 않는다.
     * 벤더중립 — JPA 비관락은 {@code SELECT ... FOR UPDATE} 로 매핑된다.
     *
     * <p>계약: 호출자 트랜잭션 안에서만 의미가 있고, 행이 없으면 아무것도 잠그지 않는다(빈 Optional).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM CodeCollection c WHERE c.id = :id")
    Optional<CodeCollection> lockById(@Param("id") Long id);

    /**
     * 자동 수집 한 회차를 잡는다 — 읽은 마지막 수집 시각이 그대로일 때만 지금으로 옮긴다. 1 이면 이 호출이 잡았다.
     * 두 instance 가 같은 회차를 보면 한쪽만 1 을 받는다.
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE CodeCollection c SET c.lastCollectedAt = :now WHERE c.id = :id AND c.lastCollectedAt = :seen")
    int claimAfter(@Param("id") Long id, @Param("seen") LocalDateTime seen, @Param("now") LocalDateTime now);

    /** {@link #claimAfter} 의 한 번도 수집하지 않은 수집 한 벌 판. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE CodeCollection c SET c.lastCollectedAt = :now WHERE c.id = :id AND c.lastCollectedAt IS NULL")
    int claimFirst(@Param("id") Long id, @Param("now") LocalDateTime now);
}
