package com.daquv.quvi.chat.repository;

import com.daquv.quvi.chat.entity.ChatTextStore;
import com.daquv.quvi.chat.entity.ChatTextStoreId;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
public interface ChatTextStoreRepository extends JpaRepository<ChatTextStore, ChatTextStoreId> {

    List<ChatTextStore> findByEntityTypeAndEntityIdAndFieldNameOrderBySeqAsc(
            String entityType, String entityId, String fieldName);

    List<ChatTextStore> findByEntityTypeAndEntityIdInAndFieldNameOrderByEntityIdAscSeqAsc(
            String entityType, List<String> entityIds, String fieldName);

    @Modifying
    @Query("DELETE FROM QuviChatTextStore t WHERE t.entityType = :entityType "
            + "AND t.entityId = :entityId AND t.fieldName = :fieldName")
    void deleteByEntityTypeAndEntityIdAndFieldName(@Param("entityType") String entityType,
                                                   @Param("entityId") String entityId,
                                                   @Param("fieldName") String fieldName);

    List<ChatTextStore> findByEntityTypeAndFieldNameOrderByEntityIdAscSeqAsc(String entityType, String fieldName);

    @Modifying
    @Query("DELETE FROM QuviChatTextStore t WHERE t.entityType = :entityType AND t.fieldName = :fieldName")
    int deleteByEntityTypeAndFieldName(@Param("entityType") String entityType, @Param("fieldName") String fieldName);

    @Modifying
    @Query("DELETE FROM QuviChatTextStore t WHERE t.entityType = :entityType AND t.entityId = :entityId")
    void deleteByEntityTypeAndEntityId(@Param("entityType") String entityType,
                                       @Param("entityId") String entityId);

    @Modifying
    @Query("DELETE FROM QuviChatTextStore t WHERE t.entityType = :entityType AND t.entityId IN :entityIds")
    int deleteByEntityTypeAndEntityIdIn(@Param("entityType") String entityType,
                                        @Param("entityIds") List<String> entityIds);
}
