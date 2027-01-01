package com.daquv.quviagent.store;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringRoomFileRepository extends Repository<QuringRoomFile, String> {

    QuringRoomFile save(QuringRoomFile file);

    Optional<QuringRoomFile> findById(String fileId);

    @Query("SELECT f FROM QuringRoomFile f WHERE f.workflowId IN :ids ORDER BY f.workflowId, f.fileSeq, f.fileId")
    List<QuringRoomFile> ofWorkflows(@Param("ids") Collection<String> workflowIds);

    // 아직 아무 말에도 실리지 않은, 그 사람이 그 방에 올린 것에만 쓴다 — 0 이면 실을 수 없는 파일이다.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringRoomFile f SET f.workflowId = :workflowId, f.fileSeq = :seq WHERE f.fileId = :id"
            + " AND f.sessionId = :sessionId AND f.uploadedBy = :person AND f.workflowId IS NULL")
    int attach(@Param("id") String fileId, @Param("sessionId") String sessionId, @Param("person") String person,
               @Param("workflowId") String workflowId, @Param("seq") int seq);

    @Query("SELECT f FROM QuringRoomFile f WHERE f.workflowId IS NULL AND f.createdAt < :before ORDER BY f.fileId")
    List<QuringRoomFile> unsentBefore(@Param("before") LocalDateTime before, Pageable page);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringRoomFile f WHERE f.fileId IN :ids")
    int deleteAllIn(@Param("ids") Collection<String> fileIds);
}
