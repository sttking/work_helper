package com.daquv.quviagent.account;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

interface QuringUserRepository extends Repository<QuringUser, String> {

    /** 묘비도, 대소문자만 다른 id 도 센다 — 계정을 만드는 자리는 모두 이것으로 id 가 비었는지 본다. */
    @Query("select count(u) from QuringUser u where lower(u.userId) = lower(:id)")
    long countIgnoreCase(@Param("id") String userId);

    @Query("select u from QuringUser u where u.userId = :id and u.deletedAt is null")
    Optional<QuringUser> findLive(@Param("id") String userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from QuringUser u where u.userId = :id and u.deletedAt is null")
    Optional<QuringUser> lockLive(@Param("id") String userId);

    /** 그 역할을 가진 계정 줄을 이 트랜잭션이 끝날 때까지 잠근다 — 서로 막지 않게 늘 id 순서다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from QuringUser u where u.deletedAt is null and u.userId in"
            + " (select r.userId from QuringUserRole r where r.role = :role) order by u.userId")
    List<QuringUser> lockLiveHolders(@Param("role") Role role);

    // 대소문자만 다른 id 를 같은 사람으로 본다 — IdP 의 email 로 계정을 한 번 찾을 때만 쓴다.
    @Query("select u from QuringUser u where lower(u.userId) = lower(:id) and u.deletedAt is null")
    Optional<QuringUser> findLiveIgnoreCase(@Param("id") String userId);

    @Query("select u from QuringUser u where u.deletedAt is null order by u.userId")
    List<QuringUser> findAllLive();

    @Query("select u from QuringUser u where u.deletedAt is null and u.userId in :ids")
    List<QuringUser> findLiveIn(@Param("ids") Collection<String> userIds);

    @Query("select u from QuringUser u where u.deletedAt is null and u.universeId = :universeId order by u.userId")
    List<QuringUser> findLiveInUniverse(@Param("universeId") Long universeId);

    @Query("select u from QuringUser u where u.deletedAt is null and u.uiProbeAllowed > 0")
    List<QuringUser> findLiveUiProbeAllowed();

    long count();

    QuringUser save(QuringUser user);
}
