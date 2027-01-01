package com.daquv.quviagent.store;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringSessionGroupRepository extends Repository<QuringSessionGroup, String> {

    QuringSessionGroup save(QuringSessionGroup group);

    @Query("SELECT g FROM QuringSessionGroup g WHERE g.groupId = :groupId AND g.memberId = :memberId")
    Optional<QuringSessionGroup> findOwned(@Param("groupId") String groupId, @Param("memberId") String memberId);

    @Query("SELECT g FROM QuringSessionGroup g WHERE g.memberId = :memberId ORDER BY g.createdAt ASC, g.groupId ASC")
    List<QuringSessionGroup> findByMember(@Param("memberId") String memberId);

    void delete(QuringSessionGroup group);
}
