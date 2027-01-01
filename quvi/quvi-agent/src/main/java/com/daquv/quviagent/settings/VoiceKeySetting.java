package com.daquv.quviagent.settings;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 보이스를 부르는 단축키 — 사람이 고르지 않았을 때의 배포 기본. {@link #OFF} 면 키가 없다. */
@Service
public class VoiceKeySetting {

    static final String KEY = "voice.key";
    static final String FIRST = "Ctrl+Shift+Space";
    public static final String OFF = "off";
    // 화면과 데스크톱 앱이 같은 꼴을 읽는다. Ctrl·Alt·Meta 없는 키는 F1~F12 뿐이다 — 글자 하나를 잡으면 모든 프로그램에서 그 글자를 칠 수 없다.
    // F6 만으로는 데스크톱 앱이 승인 판으로 가는 키다.
    private static final Pattern FORM = Pattern.compile(
            "(?!F6$)(?=.*(?:Ctrl|Alt|Meta|F\\d))(?:Ctrl\\+)?(?:Alt\\+)?(?:Shift\\+)?(?:Meta\\+)?(?:Space|[A-Z]|[0-9]|F(?:[1-9]|1[0-2]))");

    private final DeploymentSettingRepository settings;

    VoiceKeySetting(DeploymentSettingRepository settings) {
        this.settings = settings;
    }

    public static boolean valid(String key) {
        return OFF.equals(key) || FORM.matcher(key).matches();
    }

    @Transactional(readOnly = true)
    public String get() {
        return settings.findBySettingKeyIn(List.of(KEY)).stream().map(DeploymentSetting::getSettingValue)
                .filter(VoiceKeySetting::valid).findFirst().orElse(FIRST);
    }

    /** @throws SettingRejectedException 단축키로 쓸 수 없는 글 */
    @Transactional
    public void change(String actor, String key) {
        if (key == null || !valid(key)) {
            throw new SettingRejectedException("key must be written like " + FIRST + ", with Ctrl, Alt or Meta unless it is F1 to F12 but not F6 alone, or be "
                    + OFF);
        }
        LocalDateTime at = LocalDateTime.now(Clock.systemUTC());
        DeploymentSetting row = settings.findBySettingKeyIn(List.of(KEY)).stream().findFirst().orElse(null);
        if (row == null) {
            row = DeploymentSetting.builder().settingKey(KEY).settingValue(key).updatedBy(actor).updatedAt(at).build();
        } else {
            row.change(key, actor, at);
        }
        settings.save(row);
    }
}
