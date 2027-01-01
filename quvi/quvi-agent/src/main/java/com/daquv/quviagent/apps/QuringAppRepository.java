package com.daquv.quviagent.apps;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

interface QuringAppRepository extends Repository<QuringApp, String> {

    QuringApp saveAndFlush(QuringApp app);

    Optional<QuringApp> findById(String appId);

    List<QuringApp> findByDeletedAtIsNullOrderByAppId();

    /** 이 줄을 이 트랜잭션이 끝날 때까지 잠근다 — 한 앱의 공유·삭제가 줄을 선다. 지워진 앱은 잠그지 않는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from QuringApp a where a.appId = :id and a.deletedAt is null")
    Optional<QuringApp> lockLive(@Param("id") String id);

    /** 사람이 가진 앱의 공유 범위 — 살아 있는 앱만. 같은 트랜잭션이 잠그며 읽은 줄이 낡은 채 남지 않게 비운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE QuringApp a SET a.visibility = :visibility, a.updatedAt = :now "
            + "WHERE a.appId = :id AND a.ownerUserId IS NOT NULL AND a.deletedAt IS NULL")
    int setVisibility(@Param("id") String id, @Param("visibility") String visibility, @Param("now") LocalDateTime now);

    /** 디렉터리에서 들어온 살아 있는 앱을, 읽었던 해시일 때만 새 번들로 — 다른 인스턴스가 먼저 바꿨으면 0 줄이다. */
    @Modifying
    @Query("UPDATE QuringApp a SET a.name = :name, a.icon = :icon, a.rail = :rail, a.needs = :needs, "
            + "a.bundleHash = :hash, a.updatedAt = :now "
            + "WHERE a.appId = :id AND a.bundleHash = :previousHash AND a.installPath = 'directory' "
            + "AND a.deletedAt IS NULL")
    int replaceDirectoryBundle(@Param("id") String id, @Param("previousHash") String previousHash,
                               @Param("name") String name, @Param("icon") String icon, @Param("rail") String rail,
                               @Param("needs") String needs, @Param("hash") String hash,
                               @Param("now") LocalDateTime now);

    /** API 로 고친다 — 살아 있는 앱만. 고친 앱은 이후 api 소유라 디렉터리 가져오기가 덮어쓰지 않는다. */
    @Modifying
    @Query("UPDATE QuringApp a SET a.name = :name, a.icon = :icon, a.rail = :rail, a.needs = :needs, "
            + "a.bundleHash = :hash, a.installPath = 'api', a.updatedAt = :now "
            + "WHERE a.appId = :id AND a.deletedAt IS NULL")
    int updateLive(@Param("id") String id, @Param("name") String name, @Param("icon") String icon,
                   @Param("rail") String rail, @Param("needs") String needs, @Param("hash") String hash,
                   @Param("now") LocalDateTime now);

    /** 아이콘만 바꾼 번들로 — 읽었던 해시일 때만. 그 사이에 저장된 앱을 옛 화면으로 되돌리지 않게 0 줄이다. */
    @Modifying
    @Query("UPDATE QuringApp a SET a.icon = :icon, a.bundleHash = :hash, a.updatedAt = :now "
            + "WHERE a.appId = :id AND a.bundleHash = :previousHash AND a.deletedAt IS NULL")
    int replaceIcon(@Param("id") String id, @Param("previousHash") String previousHash, @Param("icon") String icon,
                    @Param("hash") String hash, @Param("now") LocalDateTime now);

    /** 지워진 줄을 같은 id 의 새 앱으로 되살린다 — 지워진 줄에서만. */
    @Modifying
    @Query("UPDATE QuringApp a SET a.name = :name, a.icon = :icon, a.rail = :rail, a.needs = :needs, "
            + "a.bundleHash = :hash, a.installPath = 'api', a.ownedBy = 'deployment', a.ownerUserId = NULL, "
            + "a.visibility = NULL, a.createdAt = :now, a.updatedAt = :now, "
            + "a.deletedAt = NULL WHERE a.appId = :id AND a.deletedAt IS NOT NULL")
    int reviveDeleted(@Param("id") String id, @Param("name") String name, @Param("icon") String icon,
                      @Param("rail") String rail, @Param("needs") String needs, @Param("hash") String hash,
                      @Param("now") LocalDateTime now);

    @Modifying
    @Query("UPDATE QuringApp a SET a.deletedAt = :now, a.updatedAt = :now "
            + "WHERE a.appId = :id AND a.deletedAt IS NULL")
    int markDeleted(@Param("id") String id, @Param("now") LocalDateTime now);
}
