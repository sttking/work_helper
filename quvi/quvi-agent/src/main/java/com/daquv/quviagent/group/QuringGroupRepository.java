package com.daquv.quviagent.group;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringGroupRepository extends Repository<QuringGroup, Long> {

    /** 지운 것도 준다. */
    Optional<QuringGroup> findById(Long groupId);

    @Query("select g from QuringGroup g where g.deletedAt is null order by g.name, g.groupId")
    List<QuringGroup> findAllLive();

    @Query("select g from QuringGroup g where g.groupId = :id and g.deletedAt is null")
    Optional<QuringGroup> findLive(@Param("id") Long groupId);

    /** 지운 것도 센다 — 첫 기동이 그 Universe 에 다시 만들지 않게 기억하는 자리다. */
    long countByMadeForUniverseId(Long universeId);

    @Query("select g from QuringGroup g where g.madeForUniverseId = :universeId and g.deletedAt is null")
    Optional<QuringGroup> findLiveMadeFor(@Param("universeId") Long universeId);

    @Query("select g from QuringGroup g where g.source = :source and g.deletedAt is null order by g.name, g.groupId")
    List<QuringGroup> findLiveOf(@Param("source") GroupSource source);

    @Query("select g from QuringGroup g where g.source = :source and g.idpKey = :key and g.deletedAt is null"
            + " order by g.groupId")
    List<QuringGroup> findLiveByIdpKey(@Param("source") GroupSource source, @Param("key") String idpKey);

    QuringGroup save(QuringGroup group);
}
