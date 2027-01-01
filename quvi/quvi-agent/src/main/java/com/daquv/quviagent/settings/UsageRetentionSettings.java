package com.daquv.quviagent.settings;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.usage.UsageRetention;

import lombok.extern.slf4j.Slf4j;

/** 사용량 이력을 며칠 보관하는가 — 저장한 값이 없으면 0(지우지 않음)이다. 계정 하나가 한 해에 많아야 21만 줄이라 처음 값에 끝을 두지 않는다. */
@Slf4j
@Service
public class UsageRetentionSettings implements UsageRetention.Days {

    static final String KEY = "usage.retentionDays";

    private final DeploymentSettingRepository settings;

    UsageRetentionSettings(DeploymentSettingRepository settings) {
        this.settings = settings;
    }

    @Override
    @Transactional(readOnly = true)
    public int days() {
        return settings.findBySettingKeyIn(List.of(KEY)).stream().findFirst().map(row -> parse(row.getSettingValue()))
                .orElse(0);
    }

    /** @throws SettingRejectedException 범위 밖의 값 */
    @Transactional
    public void change(String actor, int days) {
        if (days < 0 || days > ConversationRetentionSettings.MAX_DAYS) {
            throw new SettingRejectedException("days must be between 0 (keep forever) and "
                    + ConversationRetentionSettings.MAX_DAYS);
        }
        LocalDateTime at = LocalDateTime.now(Clock.systemUTC());
        DeploymentSetting row = settings.findBySettingKeyIn(List.of(KEY)).stream().findFirst().orElse(null);
        if (row == null) {
            settings.save(DeploymentSetting.builder().settingKey(KEY).settingValue(String.valueOf(days))
                    .updatedBy(actor).updatedAt(at).build());
        } else {
            row.change(String.valueOf(days), actor, at);
            settings.save(row);
        }
    }

    // 읽지 못한 값으로는 지우지 않는다.
    private static int parse(String value) {
        try {
            int days = Integer.parseInt(value.trim());
            return days < 0 || days > ConversationRetentionSettings.MAX_DAYS ? 0 : days;
        } catch (NumberFormatException e) {
            log.warn("[usage-retention] 저장된 보관 일수를 읽지 못해 지우지 않는다");
            return 0;
        }
    }
}
