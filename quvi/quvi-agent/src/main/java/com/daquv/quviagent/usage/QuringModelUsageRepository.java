package com.daquv.quviagent.usage;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringModelUsageRepository extends Repository<QuringModelUsage, QuringModelUsageId> {

    QuringModelUsage saveAndFlush(QuringModelUsage row);

    // 읽고 쓰면 다른 인스턴스가 그사이 더한 것을 잃는다 — 더하기를 한 문장으로 한다.
    @Modifying
    @Query("UPDATE QuringModelUsage u SET u.inputTokens = u.inputTokens + :input,"
            + " u.cachedInputTokens = u.cachedInputTokens + :cached, u.outputTokens = u.outputTokens + :output"
            + " WHERE u.orchestrator = :orchestrator AND u.modelName = :model AND u.bucketStart = :bucket")
    int add(@Param("orchestrator") String orchestrator, @Param("model") String model,
            @Param("bucket") LocalDateTime bucket, @Param("input") long input, @Param("cached") long cached,
            @Param("output") long output);

    @Query("SELECT u.orchestrator, u.modelName, u.bucketStart, u.inputTokens, u.cachedInputTokens, u.outputTokens"
            + " FROM QuringModelUsage u WHERE u.bucketStart >= :from AND u.bucketStart < :to ORDER BY u.bucketStart")
    List<Object[]> between(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Query("SELECT MIN(u.bucketStart) FROM QuringModelUsage u")
    LocalDateTime firstBucket();

    @Modifying
    @Query("DELETE FROM QuringModelUsage u WHERE u.bucketStart < :before")
    int deleteBefore(@Param("before") LocalDateTime before);
}
