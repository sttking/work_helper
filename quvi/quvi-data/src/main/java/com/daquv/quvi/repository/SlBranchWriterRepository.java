package com.daquv.quvi.repository;

import com.daquv.quvi.entity.SlBranchWriter;
import com.daquv.quvi.entity.SlBranchWriterId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface SlBranchWriterRepository extends JpaRepository<SlBranchWriter, SlBranchWriterId> {

    /**
     * 처음 쓴 사람으로 서기 — 이미 선 사람이면 기본키 충돌로 실패한다. 자기 트랜잭션에서 낸다: 쓰기 게이트는 읽기 전용
     * 트랜잭션 안에서도 불리고, 호출자 트랜잭션 안에서 충돌하면 PostgreSQL 은 그 트랜잭션 전체를 무른다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO SlBranchWriter (versionId, userId, firstWriteAt) VALUES (:versionId, :userId, current_timestamp)")
    int insert(@Param("versionId") Long versionId, @Param("userId") String userId);

    @Query("SELECT w.userId FROM SlBranchWriter w WHERE w.versionId = :versionId")
    List<String> findUserIdsByVersionId(@Param("versionId") Long versionId);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM SlBranchWriter w WHERE w.versionId = :versionId")
    int deleteByVersionId(@Param("versionId") Long versionId);
}
