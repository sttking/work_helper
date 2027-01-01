package com.daquv.quvi.repository;

import com.daquv.quvi.entity.ApiKey;
import com.daquv.quvi.entity.ApiKeyStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface ApiKeyRepository extends JpaRepository<ApiKey, Long> {

    Optional<ApiKey> findByKeyHashAndStatus(String keyHash, ApiKeyStatus status);

    Optional<ApiKey> findByKeyHash(String keyHash);

    /** 해시로 옮기기 전 옛 행 — 평문 비교는 이 경로만 한다. */
    Optional<ApiKey> findByLegacyApiKeyAndStatus(String legacyApiKey, ApiKeyStatus status);

    Optional<ApiKey> findByLegacyApiKey(String legacyApiKey);

    List<ApiKey> findByKeyHashIsNullAndLegacyApiKeyIsNotNull();

    List<ApiKey> findAllByOrderByCreatedAtDesc();

    /**
     * 사용시각을 기록한다. 저장된 값이 {@code staleBefore} 이후면 쓰지 않고 0 을 반환한다 — 모든 요청이 한 키로 들어와도
     * 그 행의 쓰기 잠금을 분 단위로만 잡게 하려는 것이다. 행이 없을 때(폐기된 키의 뒤늦은 갱신)도 0 이며 무시해도 된다.
     *
     * <p>읽고-쓰고가 아니라 DB 가 직접 쓰게 두는 이유는 동시 요청이다 — 같은 키로 두 요청이 겹치면
     * read-modify-write 는 한쪽 시각을 조용히 덮어쓴다. 인스턴스가 하나여도 발생한다.</p>
     */
    @Modifying
    @Query("UPDATE ApiKey k SET k.lastUsedAt = :now WHERE k.id = :id AND (k.lastUsedAt IS NULL OR k.lastUsedAt < :staleBefore)")
    int touchLastUsedAt(@Param("id") Long id, @Param("now") LocalDateTime now, @Param("staleBefore") LocalDateTime staleBefore);
}
