package com.daquv.quviagent.store;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringTextStoreRepository extends Repository<QuringTextStore, QuringTextStoreId> {

    QuringTextStore save(QuringTextStore piece);

    @Query("SELECT p FROM QuringTextStore p WHERE p.entityType = :type AND p.entityId IN :ids AND p.fieldName = :field"
            + " ORDER BY p.entityId, p.seq")
    List<QuringTextStore> findPieces(@Param("type") String type, @Param("ids") Collection<String> ids,
                                       @Param("field") String field);

    @Query("SELECT p.content FROM QuringTextStore p WHERE p.entityType = :type AND p.entityId = :id"
            + " AND p.fieldName = :field ORDER BY p.seq")
    List<String> findContents(@Param("type") String type, @Param("id") String id, @Param("field") String field);

    @Query("SELECT p FROM QuringTextStore p WHERE p.entityType = :type AND p.entityId IN :ids"
            + " ORDER BY p.entityId, p.fieldName, p.seq")
    List<QuringTextStore> findAllPieces(@Param("type") String type, @Param("ids") Collection<String> ids);

    @Query("SELECT p FROM QuringTextStore p WHERE p.entityType = :type AND p.entityId IN :ids AND p.fieldName IN :fields"
            + " ORDER BY p.entityId, p.fieldName, p.seq")
    List<QuringTextStore> findFields(@Param("type") String type, @Param("ids") Collection<String> ids,
                                     @Param("fields") Collection<String> fields);

    @Query("SELECT DISTINCT p.entityId FROM QuringTextStore p WHERE p.entityType = :type"
            + " AND p.entityId LIKE :pattern ESCAPE '!'")
    List<String> findEntityIds(@Param("type") String type, @Param("pattern") String pattern);

    @Modifying
    @Query("DELETE FROM QuringTextStore p WHERE p.entityType = :type AND p.entityId = :id AND p.fieldName = :field")
    int deleteField(@Param("type") String type, @Param("id") String id, @Param("field") String field);

    @Modifying
    @Query("DELETE FROM QuringTextStore p WHERE p.entityType = :type AND p.entityId = :id")
    int deleteEntity(@Param("type") String type, @Param("id") String id);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringTextStore p WHERE p.entityType = :type AND NOT EXISTS "
            + "(SELECT 1 FROM QuringConfirmation c WHERE c.confirmationId = p.entityId)")
    int deleteOrphanedConfirmations(@Param("type") String type);
}
