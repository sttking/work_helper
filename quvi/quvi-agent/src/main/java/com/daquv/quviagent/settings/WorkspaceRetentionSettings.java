package com.daquv.quviagent.settings;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.workspace.SessionWorkspaceService;

import lombok.extern.slf4j.Slf4j;

/**
 * 대화의 파일(첨부와 결과)을 마지막 활동 뒤 며칠 두는가 — 운영자가 저장한 값이 있으면 그것이, 없으면 배포의 환경 값이, 둘 다 없으면 90 이
 * 선다. 0 은 지우지 않음이다. 읽을 때마다 DB 에서 읽어 인스턴스가 여럿이어도 다음 정리부터 같다.
 */
@Slf4j
@Service
public class WorkspaceRetentionSettings implements SessionWorkspaceService.RetentionDays {

    static final String KEY = "workspace.retentionDays";

    /** @param deploymentDefault 저장한 값이 없을 때 서는 배포의 환경 값 */
    public record Current(int days, int deploymentDefault, boolean stored) {
    }

    private final DeploymentSettingRepository settings;
    private final int deploymentDefault;

    WorkspaceRetentionSettings(DeploymentSettingRepository settings,
                               @Value("${quvi.agent.workspace.retention-days:90}") int deploymentDefault) {
        this.settings = settings;
        this.deploymentDefault = Math.max(0, Math.min(deploymentDefault, ConversationRetentionSettings.MAX_DAYS));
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
        DeploymentSetting row = settings.findBySettingKeyIn(List.of(KEY)).stream().findFirst().orElse(null);
        if (days == null) {
            if (row != null) {
                settings.deleteById(KEY);
            }
            return current();
        }
        if (days < 0 || days > ConversationRetentionSettings.MAX_DAYS) {
            throw new SettingRejectedException("days must be between 0 (keep forever) and "
                    + ConversationRetentionSettings.MAX_DAYS);
        }
        LocalDateTime at = LocalDateTime.now(Clock.systemUTC());
        if (row == null) {
            settings.save(DeploymentSetting.builder().settingKey(KEY).settingValue(String.valueOf(days))
                    .updatedBy(actor).updatedAt(at).build());
        } else {
            row.change(String.valueOf(days), actor, at);
            settings.save(row);
        }
        return current();
    }

    // 읽지 못한 줄은 없는 줄로 보고 배포의 값이 선다 — 깨진 줄이 엉뚱한 기간으로 파일을 지우게 하지 않는다.
    private static Integer parse(String value) {
        try {
            int days = Integer.parseInt(value.trim());
            return days < 0 || days > ConversationRetentionSettings.MAX_DAYS ? null : days;
        } catch (NumberFormatException e) {
            log.warn("[workspace-retention] 저장된 보관 일수를 읽지 못해 배포의 값으로 돈다");
            return null;
        }
    }
}
