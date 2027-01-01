package com.daquv.quviagent.store;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringMessageReactionRepository extends Repository<QuringMessageReaction, String> {

    QuringMessageReaction save(QuringMessageReaction reaction);

    @Query("SELECT r FROM QuringMessageReaction r WHERE r.sessionId = :sessionId AND r.entryId = :entryId"
            + " AND r.userId = :userId AND r.emoji = :emoji")
    Optional<QuringMessageReaction> findOne(@Param("sessionId") String sessionId, @Param("entryId") String entryId,
                                            @Param("userId") String userId, @Param("emoji") String emoji);

    @Query("SELECT r FROM QuringMessageReaction r WHERE r.sessionId = :sessionId AND r.entryId IN :entryIds"
            + " ORDER BY r.createdAt ASC, r.reactionId ASC")
    List<QuringMessageReaction> findByEntries(@Param("sessionId") String sessionId,
                                              @Param("entryIds") Collection<String> entryIds);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringMessageReaction r WHERE r.reactionId = :id")
    int deleteById(@Param("id") String reactionId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM QuringMessageReaction r WHERE r.sessionId = :sessionId AND r.entryId = :entryId")
    int deleteByEntry(@Param("sessionId") String sessionId, @Param("entryId") String entryId);
}
