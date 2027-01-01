package com.daquv.quviagent.settings;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 보이스가 에이전트에게 맡긴 일을 기다리게 하며 하는 말 — 사람이 고르지 않았을 때의 배포 기본. 결과·실패·카드를 알리는 말은 여기 없다: 끌 수 없다.
 */
@Service
public class VoiceWaitingSetting {

    public static final String OFF = "off";
    static final Set<String> TAKING_ON = Set.of("said", "silent");
    // 5초부터 1시간까지. 그보다 잦으면 말이 끝나기 전에 다음 말이 온다.
    private static final Pattern SECONDS = Pattern.compile("[5-9]|[1-9][0-9]{1,2}|[12][0-9]{3}|3[0-5][0-9]{2}|3600");
    private static final String TAKING_ON_KEY = "voice.waiting.takingOn";
    private static final String STILL_AFTER_KEY = "voice.waiting.stillAfter";
    private static final String STILL_EVERY_KEY = "voice.waiting.stillEvery";
    private static final Words FIRST = new Words("said", "20", OFF);

    /** {@code stillAfter} 와 {@code stillEvery} 는 초, 또는 {@link #OFF}. */
    public record Words(String takingOn, String stillAfter, String stillEvery) {
    }

    private final DeploymentSettingRepository settings;

    VoiceWaitingSetting(DeploymentSettingRepository settings) {
        this.settings = settings;
    }

    static boolean secondsOrOff(String value) {
        return OFF.equals(value) || SECONDS.matcher(value).matches();
    }

    @Transactional(readOnly = true)
    public Words get() {
        Map<String, String> stored = rows().values().stream()
                .collect(Collectors.toMap(DeploymentSetting::getSettingKey, DeploymentSetting::getSettingValue));
        String takingOn = stored.get(TAKING_ON_KEY);
        return new Words(takingOn != null && TAKING_ON.contains(takingOn) ? takingOn : FIRST.takingOn(),
                seconds(stored.get(STILL_AFTER_KEY), FIRST.stillAfter()),
                seconds(stored.get(STILL_EVERY_KEY), FIRST.stillEvery()));
    }

    /** @throws SettingRejectedException 허용 밖의 값 — 그때는 아무것도 저장하지 않는다 */
    @Transactional
    public void change(String actor, Words words) {
        if (!TAKING_ON.contains(words.takingOn())) {
            throw new SettingRejectedException("takingOn must be said or silent");
        }
        if (!secondsOrOff(words.stillAfter()) || !secondsOrOff(words.stillEvery())) {
            throw new SettingRejectedException("stillAfter and stillEvery must be whole seconds from 5 to 3600, or " + OFF);
        }
        Map<String, DeploymentSetting> rows = rows();
        LocalDateTime at = LocalDateTime.now(Clock.systemUTC());
        Map.of(TAKING_ON_KEY, words.takingOn(), STILL_AFTER_KEY, words.stillAfter(), STILL_EVERY_KEY, words.stillEvery())
                .forEach((key, value) -> {
                    DeploymentSetting row = rows.get(key);
                    if (row == null) {
                        row = DeploymentSetting.builder().settingKey(key).settingValue(value).updatedBy(actor).updatedAt(at).build();
                    } else {
                        row.change(value, actor, at);
                    }
                    settings.save(row);
                });
    }

    private Map<String, DeploymentSetting> rows() {
        Map<String, DeploymentSetting> rows = new LinkedHashMap<>();
        settings.findBySettingKeyIn(List.of(TAKING_ON_KEY, STILL_AFTER_KEY, STILL_EVERY_KEY))
                .forEach(row -> rows.put(row.getSettingKey(), row));
        return rows;
    }

    private static String seconds(String stored, String first) {
        return stored != null && secondsOrOff(stored) ? stored : first;
    }
}
