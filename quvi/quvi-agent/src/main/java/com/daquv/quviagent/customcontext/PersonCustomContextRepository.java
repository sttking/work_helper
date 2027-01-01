package com.daquv.quviagent.customcontext;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface PersonCustomContextRepository extends Repository<PersonCustomContext, Long> {

    PersonCustomContext saveAndFlush(PersonCustomContext item);

    void delete(PersonCustomContext item);

    void flush();

    // quvi-data 의 개인 소유 갈래 그대로 — USER 이고 version 밖인 줄. 순서는 quvi-data 가 싣는 순서(priority, id)다.
    @Query("SELECT c FROM PersonCustomContext c WHERE c.ownerType = 'USER' AND c.ownerKey = :owner"
            + " AND c.versionId IS NULL ORDER BY c.priority, c.id")
    List<PersonCustomContext> findOwnedOfAnyKind(@Param("owner") String owner);

    /** 이 버전이 아는 종류만 — 모르는 것은 싣지도 고치지도 지우지도 않는다. */
    default List<PersonCustomContext> findOwned(String owner) {
        return findOwnedOfAnyKind(owner).stream().filter(c -> c.getKind() != CustomContextKind.UNREAD).toList();
    }

    @Query("SELECT c FROM PersonCustomContext c WHERE c.id = :id AND c.ownerType = 'USER' AND c.ownerKey = :owner"
            + " AND c.versionId IS NULL")
    Optional<PersonCustomContext> findOwnedOfAnyKind(@Param("owner") String owner, @Param("id") Long id);

    default Optional<PersonCustomContext> findOwned(String owner, Long id) {
        return findOwnedOfAnyKind(owner, id).filter(c -> c.getKind() != CustomContextKind.UNREAD);
    }

    /** 실릴 agent·node 만 쓴다 — 엔티티는 이 칸을 고쳐 쓰지 않는다. @return 고친 줄 수 */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE PersonCustomContext c SET c.agentTypes = :types, c.nodes = :nodes WHERE c.id = :id")
    int place(@Param("id") Long id, @Param("types") String types, @Param("nodes") String nodes);
}
