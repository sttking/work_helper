package com.daquv.quvi.repository;

import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.McpOAuthGrant;

public interface McpOAuthGrantRepository extends JpaRepository<McpOAuthGrant, String> {

    /**
     * 행을 세우되 {@code stands} 가 아니라고 하면 도로 지우고 false — 한 트랜잭션이라 지워질 행은 다른 쪽에 보이지 않는다.
     * 이미 있으면 기본키 충돌로 실패한다. 자기 트랜잭션에서 낸다: 호출자 트랜잭션 안에서 충돌하면 PostgreSQL 은 그 트랜잭션
     * 전체를 무른다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    default boolean insertIf(String grantId, String userId, String refreshJti, BooleanSupplier stands) {
        insert(grantId, userId, refreshJti);
        if (stands.getAsBoolean()) {
            return true;
        }
        deleteOne(grantId, userId);
        return false;
    }

    /** {@link #insertIf} 의 한 걸음 — 따로 부르지 않는다. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO McpOAuthGrant (grantId, userId, refreshJti) VALUES (:grantId, :userId, :refreshJti)")
    int insert(@Param("grantId") String grantId, @Param("userId") String userId,
               @Param("refreshJti") String refreshJti);

    @Query("SELECT g.refreshJti FROM McpOAuthGrant g WHERE g.grantId = :grantId AND g.userId = :userId")
    Optional<String> findRefreshJti(@Param("grantId") String grantId, @Param("userId") String userId);

    /** {@link #findRefreshJti} 를 자기 트랜잭션에서 — 호출자 트랜잭션의 낡은 스냅숏이 방금 다른 쪽이 세운 행을 가리지 않게. */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    @Query("SELECT g.refreshJti FROM McpOAuthGrant g WHERE g.grantId = :grantId AND g.userId = :userId")
    Optional<String> findCommittedRefreshJti(@Param("grantId") String grantId, @Param("userId") String userId);

    /** 지금 id 가 {@code presented} 일 때만 바꾼다 — 1 이면 이 호출이 이겼다. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE McpOAuthGrant g SET g.refreshJti = :next"
            + " WHERE g.grantId = :grantId AND g.userId = :userId AND g.refreshJti = :presented")
    int rotate(@Param("grantId") String grantId, @Param("userId") String userId,
               @Param("presented") String presented, @Param("next") String next);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM McpOAuthGrant g WHERE g.grantId = :grantId AND g.userId = :userId")
    int deleteOne(@Param("grantId") String grantId, @Param("userId") String userId);

    /** collation 에 따라 대소문자만 다른 사람의 행도 온다 — 호출자가 userId 를 정확히 견주어 거른다. */
    List<McpOAuthGrant> findByUserId(String userId);
}
