package com.daquv.quvi.chat.repository;

import com.daquv.quvi.chat.entity.ChatUserSetting;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
@ConditionalOnProperty(name = "quvi.chat.enabled", havingValue = "true", matchIfMissing = true)
public interface ChatUserSettingRepository extends JpaRepository<ChatUserSetting, Long> {

    List<ChatUserSetting> findByUserId(String userId);

    Optional<ChatUserSetting> findByUserIdAndSettingKey(String userId, String settingKey);

    List<ChatUserSetting> findBySettingKey(String settingKey);

    void deleteByUserId(String userId);

    @Modifying
    @Query("DELETE FROM QuviChatUserSetting s WHERE s.settingKey IN :settingKeys")
    int deleteBySettingKeyIn(@Param("settingKeys") Collection<String> settingKeys);
}
