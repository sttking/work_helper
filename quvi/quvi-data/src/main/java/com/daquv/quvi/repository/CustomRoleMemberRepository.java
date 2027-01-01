package com.daquv.quvi.repository;

import com.daquv.quvi.entity.CustomRoleMember;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface CustomRoleMemberRepository extends JpaRepository<CustomRoleMember, Long> {

    List<CustomRoleMember> findByCustomRoleIdOrderByUserIdAsc(Long customRoleId);

    List<CustomRoleMember> findByCustomRoleIdIn(Collection<Long> customRoleIds);

    boolean existsByCustomRoleIdAndUserId(Long customRoleId, String userId);
}
