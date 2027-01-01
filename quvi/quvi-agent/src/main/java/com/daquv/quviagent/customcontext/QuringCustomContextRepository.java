package com.daquv.quviagent.customcontext;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringCustomContextRepository extends Repository<QuringCustomContext, Long> {

    QuringCustomContext saveAndFlush(QuringCustomContext item);

    Optional<QuringCustomContext> findById(Long itemId);

    List<QuringCustomContext> findByOwnershipAndOwnerKeyOrderByCreatedAtAscItemIdAsc(Ownership ownership,
                                                                                       String ownerKey);

    void delete(QuringCustomContext item);

    void flush();

    /** 신청할 때의 revision 그대로인 줄만 바꾼다 — 그 사이 바뀌었거나 지워졌으면 0 줄이다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringCustomContext c SET c.name = :name, c.description = :description, c.status = :status, "
            + "c.revision = c.revision + 1, c.updatedBy = :by, c.updatedAt = :at "
            + "WHERE c.itemId = :id AND c.revision = :revision")
    int applyAt(@Param("id") Long id, @Param("revision") Long revision, @Param("name") String name,
                @Param("description") String description, @Param("status") String status, @Param("by") String by,
                @Param("at") LocalDateTime at);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringCustomContext c WHERE c.itemId = :id AND c.revision = :revision")
    int deleteAt(@Param("id") Long id, @Param("revision") Long revision);
}
