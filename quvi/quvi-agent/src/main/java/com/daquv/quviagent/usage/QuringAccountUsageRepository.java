package com.daquv.quviagent.usage;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

interface QuringAccountUsageRepository extends Repository<QuringAccountUsage, QuringAccountUsageId> {

    QuringAccountUsage saveAndFlush(QuringAccountUsage row);

    // 견주고 쓰는 사이에 다른 인스턴스의 읽기가 끼지 못하게 줄을 잡고 읽는다.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM QuringAccountUsage u WHERE u.orchestrator = :orchestrator AND u.accountName = :account"
            + " AND u.windowName = :window AND u.bucketStart = :bucket")
    Optional<QuringAccountUsage> locked(@Param("orchestrator") String orchestrator, @Param("account") String account,
            @Param("window") String window, @Param("bucket") LocalDateTime bucket);

    @Query("SELECT MIN(u.bucketStart) FROM QuringAccountUsage u")
    LocalDateTime firstBucket();

    // 칸만 읽는다 — 긴 기간을 엔티티로 올리면 줄마다 영속성 컨텍스트에 남는다.
    @Query("SELECT u.orchestrator, u.accountName, u.windowName, u.bucketStart, u.usedPercent, u.resetAt"
            + " FROM QuringAccountUsage u WHERE u.bucketStart >= :from AND u.bucketStart < :to ORDER BY u.bucketStart")
    List<Object[]> between(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Modifying
    @Query("DELETE FROM QuringAccountUsage u WHERE u.bucketStart < :before")
    int deleteBefore(@Param("before") LocalDateTime before);
}
