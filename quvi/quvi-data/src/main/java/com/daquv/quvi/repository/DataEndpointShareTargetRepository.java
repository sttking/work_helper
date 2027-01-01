package com.daquv.quvi.repository;

import com.daquv.quvi.entity.DataEndpointShareTarget;
import com.daquv.quvi.entity.DataEndpointShareTargetId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

public interface DataEndpointShareTargetRepository
        extends JpaRepository<DataEndpointShareTarget, DataEndpointShareTargetId> {

    List<DataEndpointShareTarget> findByBookmarkIdOrderBySharedAtAscUserIdAsc(Long bookmarkId);

    List<DataEndpointShareTarget> findByUserId(String userId);

    Optional<DataEndpointShareTarget> findByBookmarkIdAndUserId(Long bookmarkId, String userId);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM DataEndpointShareTarget t WHERE t.bookmarkId = :bookmarkId")
    int deleteByBookmarkId(@Param("bookmarkId") Long bookmarkId);

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM DataEndpointShareTarget t WHERE t.bookmarkId = :bookmarkId AND t.userId = :userId")
    int deleteOne(@Param("bookmarkId") Long bookmarkId, @Param("userId") String userId);
}
