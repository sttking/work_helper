package com.daquv.quvi.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.DeploymentSecret;

public interface DeploymentSecretRepository extends JpaRepository<DeploymentSecret, String> {

    /**
     * 이미 있으면 기본키 충돌로 실패한다. 자기 트랜잭션에서 낸다: 호출자 트랜잭션 안에서 충돌하면 PostgreSQL 은 그 트랜잭션
     * 전체를 무른다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO DeploymentSecret (secretName, secretValue) VALUES (:secretName, :secretValue)")
    int insert(@Param("secretName") String secretName, @Param("secretValue") String secretValue);

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    @Query("SELECT s.secretValue FROM DeploymentSecret s WHERE s.secretName = :secretName")
    Optional<String> findValue(@Param("secretName") String secretName);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE DeploymentSecret s SET s.secretValue = :secretValue WHERE s.secretName = :secretName")
    int replace(@Param("secretName") String secretName, @Param("secretValue") String secretValue);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM DeploymentSecret s WHERE s.secretName = :secretName")
    int deleteOne(@Param("secretName") String secretName);
}
