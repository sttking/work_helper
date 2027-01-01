package com.daquv.quviagent.account;

import java.util.Optional;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

interface QuviUniverseRepository extends Repository<QuviUniverse, Long> {

    /**
     * quvi-data 의 해체 표시가 잠그는 그 줄을 잠그며 읽는다 — 표시는 Universe 줄만, 계정 쓰기는 계정 줄만 쓰므로 잠금 없이는 둘이 서로를
     * 못 본 채 함께 커밋해, 곧 사라질 Universe 에 사람이 선다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from QuviUniverse u where u.universeId = :id")
    Optional<QuviUniverse> lockById(@Param("id") Long universeId);

    /** 계약: 계정에 그 Universe 를 적는 트랜잭션 안에서, 적기 전에 부른다. 없거나 해체 중이면 거짓이다. */
    default boolean lockAssignable(Long universeId) {
        return lockById(universeId).filter(u -> !u.isDeleting()).isPresent();
    }
}
