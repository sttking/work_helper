package com.daquv.quviagent.settings;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quviagent.store.RoomRetention;
import com.daquv.quviagent.store.RoomStore.Kind;

import lombok.extern.slf4j.Slf4j;

/**
 * 사람의 방의 배포 설정 — 방 종류마다 말을 며칠 보관하는가(0 이면 지우지 않는다), 새 방을 에이전트가 읽는가, 방 하나의 에이전트 읽기를
 * 설정 권한을 가진 사람만 바꾸는가. 저장한 값이 없으면 지우지 않고, 에이전트가 읽고, 방의 사람이 바꾼다.
 */
@Slf4j
@Service
public class RoomSettings implements RoomRetention.Days {

    static final String AGENTS_READ = "rooms.agentsRead";
    static final String ACCESS_RESTRICTED = "rooms.agentAccessRestricted";
    private static final Map<Kind, String> DAYS = Map.of(Kind.DIRECT, "rooms.retentionDays.direct",
            Kind.GROUP, "rooms.retentionDays.group", Kind.NOTICE, "rooms.retentionDays.notice");

    /**
     * @param days             종류마다 보관 일수. 0 이면 지우지 않는다
     * @param agentsRead       새 방을 에이전트가 읽는다 — 이미 있는 방은 바꾸지 않는다
     * @param accessRestricted 방 하나의 에이전트 읽기를 이 설정의 권한을 가진 사람만 바꾼다
     */
    public record Current(Map<Kind, Integer> days, boolean agentsRead, boolean accessRestricted) {
    }

    /** 바꿀 것 — null 인 칸은 그대로 둔다. */
    public record Change(Integer directDays, Integer groupDays, Integer noticeDays, Boolean agentsRead,
                         Boolean accessRestricted) {
    }

    private final DeploymentSettingRepository settings;

    RoomSettings(DeploymentSettingRepository settings) {
        this.settings = settings;
    }

    @Transactional(readOnly = true)
    public Current current() {
        Map<String, String> stored = settings.findBySettingKeyIn(List.of(DAYS.get(Kind.DIRECT), DAYS.get(Kind.GROUP),
                        DAYS.get(Kind.NOTICE), AGENTS_READ, ACCESS_RESTRICTED)).stream()
                .collect(Collectors.toMap(DeploymentSetting::getSettingKey, DeploymentSetting::getSettingValue));
        Map<Kind, Integer> days = new EnumMap<>(Kind.class);
        DAYS.forEach((kind, key) -> days.put(kind, days(stored.get(key))));
        return new Current(days, !"false".equals(stored.get(AGENTS_READ)), "true".equals(stored.get(ACCESS_RESTRICTED)));
    }

    @Override
    @Transactional(readOnly = true)
    public int days(Kind kind) {
        return current().days().get(kind);
    }

    /** @throws SettingRejectedException 범위 밖의 일수 — 아무것도 바뀌지 않는다 */
    @Transactional
    public Current change(String actor, Change change) {
        Map<String, String> next = new LinkedHashMap<>();
        putDays(next, Kind.DIRECT, change.directDays());
        putDays(next, Kind.GROUP, change.groupDays());
        putDays(next, Kind.NOTICE, change.noticeDays());
        if (change.agentsRead() != null) {
            next.put(AGENTS_READ, change.agentsRead().toString());
        }
        if (change.accessRestricted() != null) {
            next.put(ACCESS_RESTRICTED, change.accessRestricted().toString());
        }
        LocalDateTime at = LocalDateTime.now(Clock.systemUTC());
        next.forEach((key, value) -> {
            DeploymentSetting row = settings.findBySettingKeyIn(List.of(key)).stream().findFirst().orElse(null);
            if (row == null) {
                row = DeploymentSetting.builder().settingKey(key).settingValue(value).updatedBy(actor).updatedAt(at)
                        .build();
            } else {
                row.change(value, actor, at);
            }
            settings.save(row);
        });
        return current();
    }

    private static void putDays(Map<String, String> next, Kind kind, Integer days) {
        if (days == null) {
            return;
        }
        if (days < 0 || days > ConversationRetentionSettings.MAX_DAYS) {
            throw new SettingRejectedException("days must be between 0 (keep forever) and "
                    + ConversationRetentionSettings.MAX_DAYS);
        }
        next.put(DAYS.get(kind), days.toString());
    }

    // 읽지 못한 줄은 지우지 않음으로 본다 — 깨진 줄이 말을 지우게 하지 않는다.
    private static int days(String value) {
        if (value == null) {
            return 0;
        }
        try {
            int days = Integer.parseInt(value.strip());
            return days < 0 || days > ConversationRetentionSettings.MAX_DAYS ? 0 : days;
        } catch (NumberFormatException e) {
            log.warn("[room-retention] 저장된 보관 일수를 읽지 못해 지우지 않는다");
            return 0;
        }
    }
}
