package com.daquv.quviagent.group;

import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringGroupUniverseRepository extends Repository<QuringGroupUniverse, QuringGroupUniverse.Key> {

    List<QuringGroupUniverse> findAll();

    List<QuringGroupUniverse> findByGroupId(Long groupId);

    QuringGroupUniverse save(QuringGroupUniverse link);

    // 비우지 않으면 앞서 읽은 줄을 같은 트랜잭션에서 지우고 다시 저장할 때 그 줄이 저장되지 않는다.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from QuringGroupUniverse l where l.groupId = :groupId")
    int deleteByGroupId(@Param("groupId") Long groupId);
}
