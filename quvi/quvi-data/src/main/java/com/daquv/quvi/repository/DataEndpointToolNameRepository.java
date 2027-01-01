package com.daquv.quvi.repository;

import com.daquv.quvi.entity.DataEndpointToolName;
import com.daquv.quvi.entity.DataEndpointToolNameId;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

public interface DataEndpointToolNameRepository extends Repository<DataEndpointToolName, DataEndpointToolNameId> {

    /**
     * 이미 있으면 기본키 충돌로 실패한다. 호출 트랜잭션에서 낸다 — 이름을 적는 행의 UPDATE 와 함께 커밋되고 함께 물러야 한다.
     * 충돌하면 PostgreSQL 은 그 트랜잭션 전체를 무른다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("INSERT INTO DataEndpointToolName (userId, toolName, bookmarkId) VALUES (:userId, :toolName, :bookmarkId)")
    int insert(@Param("userId") String userId, @Param("toolName") String toolName, @Param("bookmarkId") Long bookmarkId);

    List<DataEndpointToolName> findByUserId(String userId);

    Optional<DataEndpointToolName> findByUserIdAndToolName(String userId, String toolName);

    /** 자기 트랜잭션에서 읽는다 — {@link #insert} 가 충돌한 호출 트랜잭션은 PostgreSQL 에서 더 읽을 수 없다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    boolean existsByUserIdAndToolName(String userId, String toolName);

    /** 그 행이 든 선점만 지운다 — 같은 이름을 다른 행이 들고 있으면 그대로 둔다. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM DataEndpointToolName t WHERE t.userId = :userId AND t.toolName = :toolName "
            + "AND t.bookmarkId = :bookmarkId")
    int release(@Param("userId") String userId, @Param("toolName") String toolName,
                @Param("bookmarkId") Long bookmarkId);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM DataEndpointToolName t WHERE t.bookmarkId = :bookmarkId")
    int deleteByBookmarkId(@Param("bookmarkId") Long bookmarkId);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM DataEndpointToolName t WHERE t.userId = :userId")
    int deleteByUserId(@Param("userId") String userId);
}
