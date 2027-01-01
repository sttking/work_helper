package com.daquv.quviagent.group;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringGroupRestrictionRepository
        extends Repository<QuringGroupRestriction, QuringGroupRestriction.Key> {

    List<QuringGroupRestriction> findByGroupId(Long groupId);

    /** 엔티티가 아니라 값만 — 엔티티로 읽으면 같은 트랜잭션에서 지우고 같은 값을 다시 저장할 때 그 줄이 저장되지 않는다. */
    @Query("select r.value from QuringGroupRestriction r where r.groupId = :groupId and r.kind = :kind order by r.value")
    List<String> values(@Param("groupId") Long groupId, @Param("kind") RestrictionKind kind);

    @Query("select r from QuringGroupRestriction r where r.groupId in :groupIds")
    List<QuringGroupRestriction> findByGroupIds(@Param("groupIds") Collection<Long> groupIds);

    List<QuringGroupRestriction> findByKind(RestrictionKind kind);

    /** {@code others} 가 아닌 종류 — 이 버전이 모르는 종류도 든다. */
    @Query("select r from QuringGroupRestriction r where r.kind not in :others")
    List<QuringGroupRestriction> findByKindNotIn(@Param("others") Collection<RestrictionKind> others);

    QuringGroupRestriction save(QuringGroupRestriction restriction);

    // 비우지 않으면 앞서 읽은 줄을 같은 트랜잭션에서 지우고 다시 저장할 때 그 줄이 저장되지 않는다.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from QuringGroupRestriction r where r.groupId = :groupId")
    int deleteByGroupId(@Param("groupId") Long groupId);
}
