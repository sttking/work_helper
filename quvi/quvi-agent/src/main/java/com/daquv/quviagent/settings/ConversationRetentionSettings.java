package com.daquv.quviagent.settings;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.store.ConversationRetention;

import lombok.extern.slf4j.Slf4j;

/**
 * 대화를 몇 일 보관하는가 — 운영자가 화면에서 저장한 값이 있으면 그것이, 없으면 배포의 환경 값이 서고 둘 다 없으면 0(지우지 않음)이다.
 * 읽을 때마다 DB 에서 읽어 인스턴스가 여럿이어도 다음 주기부터 같다.
 */
@Slf4j
@Service
public class ConversationRetentionSettings implements ConversationRetention.Days {

    static final String KEY = "conversation.retentionDays";

    /** 100 년 — 이보다 큰 값은 날짜 계산이 넘친다. */
    public static final int MAX_DAYS = 36_500;

    /** @param deploymentDefault 저장한 값이 없을 때 서는 배포의 환경 값 */
    public record Current(int days, int deploymentDefault, boolean stored) {
    }

    private final DeploymentSettingRepository settings;
    private final int deploymentDefault;

    ConversationRetentionSettings(DeploymentSettingRepository settings,
                                  @Value("${quvi.agent.conversation-retention.days:0}") int deploymentDefault) {
        this.settings = settings;
        this.deploymentDefault = Math.max(0, Math.min(deploymentDefault, MAX_DAYS));
    }

    @Override
    @Transactional(readOnly = true)
    public int days() {
        return current().days();
    }

    @Transactional(readOnly = true)
    public Current current() {
        Integer stored = settings.findBySettingKeyIn(List.of(KEY)).stream().findFirst()
                .map(row -> parse(row.getSettingValue())).orElse(null);
        return stored == null ? new Current(deploymentDefault, deploymentDefault, false)
                : new Current(stored, deploymentDefault, true);
    }

    /**
     * 저장한 값을 바꾼다. {@code days} 가 null 이면 저장한 값을 지워 배포의 환경 값이 다시 선다.
     *
     * @throws SettingRejectedException 범위 밖의 값
     */
    @Transactional
    public Current change(String actor, Integer days) {
        if (days == null) {
            if (!settings.findBySettingKeyIn(List.of(KEY)).isEmpty()) {
                settings.deleteById(KEY);
            }
            return current();
        }
        if (days < 0 || days > MAX_DAYS) {
            throw new SettingRejectedException("days must be between 0 (keep forever) and " + MAX_DAYS);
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
        return current();
    }

    // 읽지 못한 줄은 없는 줄로 보고 배포의 값이 선다 — 깨진 줄이 엉뚱한 기간으로 대화를 지우게 하지 않는다.
    private static Integer parse(String value) {
        try {
            int days = Integer.parseInt(value.trim());
            return days < 0 || days > MAX_DAYS ? null : days;
        } catch (NumberFormatException e) {
            log.warn("[conversation-retention] 저장된 보관 일수를 읽지 못해 배포의 값으로 돈다");
            return null;
        }
    }
}
