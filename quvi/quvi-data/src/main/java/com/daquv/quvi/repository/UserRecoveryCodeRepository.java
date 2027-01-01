package com.daquv.quvi.repository;

import com.daquv.quvi.entity.UserRecoveryCode;
import com.daquv.quvi.entity.UserRecoveryCodeId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface UserRecoveryCodeRepository extends JpaRepository<UserRecoveryCode, UserRecoveryCodeId> {

    long countByUserId(String userId);

    void deleteByUserId(String userId);

    /** 1 이면 이 호출이 코드를 썼고, 0 이면 없거나 동시에 다른 호출이 먼저 썼다 — 한 번만 쓰기를 원자적으로 지킨다. */
    // 파생 deleteBy 로 되돌리지 말 것 — 읽어 온 엔티티 수를 돌려주고, 동시에 진 쪽은 0 대신 낙관적 잠금 실패로 터진다.
    @Modifying
    @Query("delete from UserRecoveryCode c where c.userId = :userId and c.codeHash = :codeHash")
    int consume(@Param("userId") String userId, @Param("codeHash") String codeHash);
}
