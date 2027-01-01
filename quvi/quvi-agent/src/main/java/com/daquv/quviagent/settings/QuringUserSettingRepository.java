package com.daquv.quviagent.settings;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface QuringUserSettingRepository extends Repository<QuringUserSetting, Long> {

    QuringUserSetting save(QuringUserSetting setting);

    Optional<QuringUserSetting> findByUserIdAndSettingKey(String userId, String settingKey);

    List<QuringUserSetting> findByUserId(String userId);

    void delete(QuringUserSetting setting);

    @Modifying
    @Query("delete from QuringUserSetting s where s.userId = :userId")
    int deleteByUserId(@Param("userId") String userId);
}
