package com.daquv.quviagent.customcontext;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

interface QuviTextPieceRepository extends Repository<QuviTextPiece, QuviTextPieceId> {

    @Query("SELECT p FROM QuviTextPiece p WHERE p.entityType = :type AND p.entityId IN :ids AND p.fieldName = :field"
            + " ORDER BY p.entityId, p.seq")
    List<QuviTextPiece> findPieces(@Param("type") String type, @Param("ids") Collection<String> ids,
                                   @Param("field") String field);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM QuviTextPiece p WHERE p.entityType = :type AND p.entityId = :id AND p.fieldName = :field"
            + " ORDER BY p.seq")
    List<QuviTextPiece> lockPieces(@Param("type") String type, @Param("id") String id, @Param("field") String field);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM QuviTextPiece p WHERE p.entityType = :type AND p.entityId = :id AND p.fieldName = :field")
    int deleteField(@Param("type") String type, @Param("id") String id, @Param("field") String field);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM QuviTextPiece p WHERE p.entityType = :type AND p.entityId = :id")
    int deleteEntity(@Param("type") String type, @Param("id") String id);
}
