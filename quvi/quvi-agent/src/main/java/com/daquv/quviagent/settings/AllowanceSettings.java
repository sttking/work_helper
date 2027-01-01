package com.daquv.quviagent.settings;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.limit.LimitKind;
import com.daquv.quviagent.limit.LimitVersions;

/** 이 배포가 Allowance 에 두는 한도(BND-C4) — 정한 적이 없으면 둘 수 있고, 거둘 때까지 이어진다. */
@Service
public class AllowanceSettings {

    static final String KEPT = "allowance.kept";
    static final String DAYS = "allowance.days";
    public static final int MAX_DAYS = 3650;

    /**
     * @param kept 다시 묻지 않기를 둘 수 있는가
     * @param days 며칠 뒤 끝나는가. 정하지 않았으면 null — 거둘 때까지
     */
    public record Rule(boolean kept, Integer days) {
    }

    /**
     * 바꿀 것 — null 인 칸은 그대로 둔다.
     *
     * @param days 0 이면 기간을 없앤다
     */
    public record Patch(Boolean kept, Integer days) {
    }

    private final DeploymentSettingRepository settings;
    private final LimitVersions limits;

    AllowanceSettings(DeploymentSettingRepository settings, LimitVersions limits) {
        this.settings = settings;
        this.limits = limits;
    }

    @Transactional(readOnly = true)
    public Rule get() {
        Map<String, String> rows = settings.findBySettingKeyIn(List.of(KEPT, DAYS)).stream()
                .collect(Collectors.toMap(DeploymentSetting::getSettingKey, DeploymentSetting::getSettingValue));
        String days = rows.get(DAYS);
        return new Rule(!"false".equals(rows.get(KEPT)), days == null ? null : Integer.valueOf(days));
    }

    /** @throws SettingRejectedException 범위 밖의 일수 — 아무것도 바뀌지 않는다 */
    @Transactional
    public Rule change(String actor, Patch patch) {
        if (patch.days() != null && (patch.days() < 0 || patch.days() > MAX_DAYS)) {
            throw new SettingRejectedException("days must be between 0 (until withdrawn) and " + MAX_DAYS);
        }
        limits.change(LimitKind.ALLOWANCES, LimitKind.DEPLOYMENT, actor, this::get, () -> {
            if (patch.kept() != null) {
                put(KEPT, patch.kept().toString(), actor);
            }
            if (patch.days() != null && patch.days() == 0) {
                if (row(DAYS) != null) {
                    settings.deleteById(DAYS);
                }
            } else if (patch.days() != null) {
                put(DAYS, patch.days().toString(), actor);
            }
            return null;
        });
        return get();
    }

    private DeploymentSetting row(String key) {
        return settings.findBySettingKeyIn(List.of(key)).stream().findFirst().orElse(null);
    }

    private void put(String key, String value, String actor) {
        LocalDateTime at = LocalDateTime.now(Clock.systemUTC());
        DeploymentSetting row = row(key);
        if (row == null) {
            row = DeploymentSetting.builder().settingKey(key).settingValue(value).updatedBy(actor).updatedAt(at).build();
        } else {
            row.change(value, actor, at);
        }
        settings.save(row);
    }
}
