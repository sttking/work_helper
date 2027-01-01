package com.daquv.quvi.repository;

import com.daquv.quvi.entity.ReportValueSlot;
import com.daquv.quvi.entity.ReportValueSlotId;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

// 읽기는 값만 낸다 — 아래 쓰기가 호출자 트랜잭션의 영속성 컨텍스트를 비우지 않아도 된다.
public interface ReportValueSlotRepository extends Repository<ReportValueSlot, ReportValueSlotId> {

    boolean existsByOwnerKeyAndUserIdAndDatasetIdx(String ownerKey, String userId, Integer datasetIdx);

    @Query("SELECT s.srcStamp FROM ReportValueSlot s"
            + " WHERE s.ownerKey = :ownerKey AND s.userId = :userId AND s.datasetIdx = :datasetIdx")
    String srcStampOf(@Param("ownerKey") String ownerKey, @Param("userId") String userId,
                      @Param("datasetIdx") Integer datasetIdx);

    /** 행마다 {ownerKey, userId, datasetIdx}. */
    @Query("SELECT s.ownerKey, s.userId, s.datasetIdx FROM ReportValueSlot s WHERE s.ownerKey = :ownerKey")
    List<Object[]> findKeysByOwnerKey(@Param("ownerKey") String ownerKey);

    /** 행마다 {ownerKey, userId, datasetIdx} — 대소문자를 가리지 않는 collation 에서는 표기만 다른 id 의 행도 온다. */
    @Query("SELECT s.ownerKey, s.userId, s.datasetIdx FROM ReportValueSlot s WHERE s.userId = :userId")
    List<Object[]> findKeysByUserId(@Param("userId") String userId);

    /** 행이 있으면 1, 없으면 0. */
    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE ReportValueSlot s SET s.srcStamp = :srcStamp"
            + " WHERE s.ownerKey = :ownerKey AND s.userId = :userId AND s.datasetIdx = :datasetIdx")
    int update(@Param("ownerKey") String ownerKey, @Param("userId") String userId,
               @Param("datasetIdx") Integer datasetIdx, @Param("srcStamp") String srcStamp);

    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("INSERT INTO ReportValueSlot (ownerKey, userId, datasetIdx, srcStamp)"
            + " VALUES (:ownerKey, :userId, :datasetIdx, :srcStamp)")
    int insert(@Param("ownerKey") String ownerKey, @Param("userId") String userId,
               @Param("datasetIdx") Integer datasetIdx, @Param("srcStamp") String srcStamp);

    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM ReportValueSlot s WHERE s.ownerKey = :ownerKey")
    int deleteByOwnerKey(@Param("ownerKey") String ownerKey);

    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM ReportValueSlot s"
            + " WHERE s.ownerKey = :ownerKey AND s.userId = :userId AND s.datasetIdx = :datasetIdx")
    int delete(@Param("ownerKey") String ownerKey, @Param("userId") String userId,
               @Param("datasetIdx") Integer datasetIdx);
}
