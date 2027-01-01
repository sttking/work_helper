package com.daquv.quvi.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.OAuthCodeUse;

/** 시각은 DB 의 {@code current_timestamp} 로 적고 판정한다 — 인스턴스마다 시계가 달라도 같은 기준으로 거둔다. */
public interface OAuthCodeUseRepository extends JpaRepository<OAuthCodeUse, String> {

    /**
     * 선점 — 이미 쓰인 code 면 기본키 충돌로 실패한다. 자기 트랜잭션에서 낸다: 호출자 트랜잭션 안에서 충돌하면 PostgreSQL 은 그
     * 트랜잭션 전체를 무른다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO OAuthCodeUse (codeJti, expiresAt) VALUES (:codeJti, current_timestamp + (:ttlSeconds) second)")
    int insert(@Param("codeJti") String codeJti, @Param("ttlSeconds") long ttlSeconds);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM OAuthCodeUse c WHERE c.codeJti = :codeJti")
    int deleteOne(@Param("codeJti") String codeJti);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM OAuthCodeUse c WHERE c.expiresAt < current_timestamp - (:graceSeconds) second")
    int deleteExpiredBefore(@Param("graceSeconds") long graceSeconds);
}
