package com.daquv.quvi.repository;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.UserRole;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface UserRoleRepository extends JpaRepository<UserRole, Long> {

    List<UserRole> findByUserId(String userId);

    List<UserRole> findByUserIdIn(Collection<String> userIds);

    /**
     * 이 역할을 가진 사람 수 — 출처가 둘이어도 한 사람은 한 번 센다. 계정이 없는 역할 행은 세지 않는다 — 세면 사용자 목록에 없는
     * 사람이 인원 수에 든다.
     */
    @Query("SELECT COUNT(DISTINCT r.userId) FROM UserRole r WHERE r.role = :role"
            + " AND EXISTS (SELECT 1 FROM User u WHERE u.userId = r.userId AND u.deletedAt IS NULL)")
    long countHolders(@Param("role") QuviRole role);
}
