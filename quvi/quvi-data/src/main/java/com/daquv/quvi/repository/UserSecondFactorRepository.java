package com.daquv.quvi.repository;

import com.daquv.quvi.entity.UserSecondFactor;
import com.daquv.quvi.entity.UserSecondFactorId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface UserSecondFactorRepository extends JpaRepository<UserSecondFactor, UserSecondFactorId> {

    List<UserSecondFactor> findByUserId(String userId);

    List<UserSecondFactor> findByUserIdAndStatus(String userId, String status);

    boolean existsByUserIdAndStatus(String userId, String status);

    void deleteByUserId(String userId);

    /** 1 이면 이 호출이 그 단계를 처음 썼다. 0 이면 동시에 온 같은 코드가 먼저 썼다 — 재사용을 원자적으로 막는다. */
    @Modifying
    @Query("update UserSecondFactor f set f.lastStep = :step "
            + "where f.userId = :userId and f.factorType = :type and f.lastStep < :step")
    int advanceStep(@Param("userId") String userId, @Param("type") String type, @Param("step") long step);
}
