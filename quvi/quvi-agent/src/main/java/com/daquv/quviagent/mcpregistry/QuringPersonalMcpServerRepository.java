package com.daquv.quviagent.mcpregistry;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface QuringPersonalMcpServerRepository extends JpaRepository<QuringPersonalMcpServer, QuringPersonalMcpServer.Key> {

    List<QuringPersonalMcpServer> findByUserIdOrderByServerNameAsc(String userId);

    Optional<QuringPersonalMcpServer> findByUserIdAndServerName(String userId, String serverName);

    int deleteByUserIdAndServerName(String userId, String serverName);

    void deleteByUserId(String userId);

    @Modifying(clearAutomatically = true)
    @Query("update QuringPersonalMcpServer s set s.secretEnc = :secret, s.updatedAt = :at"
            + " where s.userId = :user and s.serverName = :name and s.signIn = 'PERSONAL_KEY'")
    int replaceKey(@Param("user") String user, @Param("name") String name, @Param("secret") String secret,
                   @Param("at") LocalDateTime at);

    // 그새 사람이 바꾼 키를 옛 키로 되돌리지 않는다.
    @Modifying(clearAutomatically = true)
    @Query("update QuringPersonalMcpServer s set s.secretEnc = :resealed"
            + " where s.userId = :user and s.serverName = :name and s.secretEnc = :was")
    int reseal(@Param("user") String user, @Param("name") String name, @Param("was") String was,
               @Param("resealed") String resealed);
}
