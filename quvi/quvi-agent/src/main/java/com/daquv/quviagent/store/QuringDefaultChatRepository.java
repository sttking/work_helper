package com.daquv.quviagent.store;

import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringDefaultChatRepository extends Repository<QuringDefaultChat, String> {

    QuringDefaultChat save(QuringDefaultChat row);

    Optional<QuringDefaultChat> findById(String userId);

    @Query("SELECT d FROM QuringDefaultChat d WHERE d.sessionId = :sessionId")
    Optional<QuringDefaultChat> ofSession(@Param("sessionId") String sessionId);

    // 지워진 대화를 가리키는 줄을 두 인스턴스가 함께 바꿔도 하나만 이긴다.
    @Modifying
    @Query("UPDATE QuringDefaultChat d SET d.sessionId = :to, d.createdAt = :at WHERE d.userId = :userId"
            + " AND d.sessionId = :from")
    int move(@Param("userId") String userId, @Param("from") String from, @Param("to") String to,
             @Param("at") LocalDateTime at);

    @Modifying
    @Query("DELETE FROM QuringDefaultChat d WHERE d.userId = :userId")
    int deleteOf(@Param("userId") String userId);
}
