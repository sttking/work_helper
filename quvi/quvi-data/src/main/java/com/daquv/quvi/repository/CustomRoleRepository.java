package com.daquv.quvi.repository;

import com.daquv.quvi.entity.CustomRole;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CustomRoleRepository extends JpaRepository<CustomRole, Long> {

    List<CustomRole> findAllByOrderByRoleNmAsc();
}
