package com.daquv.quviagent.mcp.oauth;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringMcpClientGrantRepository extends Repository<QuringMcpClientGrant, String> {

    QuringMcpClientGrant save(QuringMcpClientGrant grant);

    Optional<QuringMcpClientGrant> findByUserIdAndServerUrl(String userId, String serverUrl);

    List<QuringMcpClientGrant> findAll();

    // 보낸 refresh 가 아직 그 줄의 것일 때만 돈다 — 인가 서버를 기다리는 사이 다른 호출이 돌렸거나 지운 grant 를 되살리지 않는다.
    @Modifying
    @Query("update QuringMcpClientGrant g set g.accessToken = :access, g.accessExpiresAt = :expiresAt,"
            + " g.refreshToken = :refresh, g.scopes = :scopes, g.updatedAt = :now"
            + " where g.grantId = :grantId and g.refreshToken = :sent")
    int refreshed(@Param("grantId") String grantId, @Param("sent") String sent, @Param("access") String access,
                  @Param("expiresAt") LocalDateTime expiresAt, @Param("refresh") String refresh,
                  @Param("scopes") String scopes, @Param("now") LocalDateTime now);

    // 사람이 새로 동의한 grant 다 — refresh 와 달리 createdAt 도 지금이 된다.
    @Modifying
    @Query("update QuringMcpClientGrant g set g.clientId = :clientId, g.accessToken = :access,"
            + " g.accessExpiresAt = :expiresAt, g.refreshToken = :refresh, g.scopes = :scopes, g.createdAt = :now,"
            + " g.updatedAt = :now"
            + " where g.grantId = :grantId")
    int replaced(@Param("grantId") String grantId, @Param("clientId") String clientId, @Param("access") String access,
                 @Param("expiresAt") LocalDateTime expiresAt, @Param("refresh") String refresh,
                 @Param("scopes") String scopes, @Param("now") LocalDateTime now);

    @Modifying
    @Query("update QuringMcpClientGrant g set g.accessToken = :access, g.refreshToken = :refresh"
            + " where g.grantId = :grantId")
    int resealed(@Param("grantId") String grantId, @Param("access") String access, @Param("refresh") String refresh);

    @Modifying
    @Query("delete from QuringMcpClientGrant g where g.grantId = :grantId and g.refreshToken = :sent")
    int deleteRejected(@Param("grantId") String grantId, @Param("sent") String sent);

    // 서버가 거절한 access token 이 아직 그 줄의 것일 때만 지운다 — 그새 다른 호출이 새로 받아 둔 grant 는 살아 있다.
    @Modifying
    @Query("delete from QuringMcpClientGrant g where g.grantId = :grantId and g.accessToken = :sent")
    int deleteRejectedAccess(@Param("grantId") String grantId, @Param("sent") String sent);

    @Modifying
    @Query("delete from QuringMcpClientGrant g where g.userId = :userId")
    int deleteByUserId(@Param("userId") String userId);

    @Modifying
    @Query("delete from QuringMcpClientGrant g where g.userId = :userId and g.serverUrl = :serverUrl")
    int deleteByUserIdAndServerUrl(@Param("userId") String userId, @Param("serverUrl") String serverUrl);
}
