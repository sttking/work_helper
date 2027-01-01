package com.daquv.quvi.repository;

import com.daquv.quvi.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 계정 행. 지운 계정의 행(묘비)도 여기 남는다 — 살아 있는 계정을 찾는 자리는 {@code Live} 가 붙은 메서드만 쓴다.
 *
 * <p>함정: 상속받은 {@code findById}·{@code findAll}·{@code findAllById}·{@code existsById}·{@code count} 는 묘비까지
 * 돌려준다. 허용 목록 밖에서 부르면 {@code DeletedAccountsStayOutOfLiveReadsTest} 가 막는다.
 */
@Repository
public interface UserRepository extends JpaRepository<User, String> {

    @Query("SELECT u FROM User u WHERE u.userId = :userId AND u.deletedAt IS NULL")
    Optional<User> findLive(@Param("userId") String userId);

    @Query("SELECT u FROM User u WHERE u.deletedAt IS NULL ORDER BY u.userId")
    List<User> findAllLive();

    // UI 점검이 한 번이라도 허락된 계정 — 지금 들어올 수 있는지(만료·회수)는 부르는 쪽이 User#isUsableNow 로 잰다.
    @Query("SELECT u FROM User u WHERE u.uiProbeAllowed > 0 AND u.deletedAt IS NULL ORDER BY u.userId")
    List<User> findAllLiveUiProbeAllowed();

    @Query("SELECT u FROM User u WHERE u.userId IN :userIds AND u.deletedAt IS NULL")
    List<User> findAllLiveById(@Param("userIds") Collection<String> userIds);

    // 같은 Universe 를 쓰는 사용자 — 가시성 축.
    @Query("SELECT u FROM User u WHERE u.universeId = :universeId AND u.deletedAt IS NULL ORDER BY u.userId")
    List<User> findLiveByUniverseId(@Param("universeId") Long universeId);

    // 배정이 빈 사용자 — 배포 기본 Universe 에 선다(SettingService#effectiveUniverseId).
    @Query("SELECT u FROM User u WHERE u.universeId IS NULL AND u.deletedAt IS NULL ORDER BY u.userId")
    List<User> findLiveUnassigned();

    boolean existsByUserIdAndDeletedAtIsNotNull(String userId);
}
