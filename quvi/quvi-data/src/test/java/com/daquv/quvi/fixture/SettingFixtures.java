package com.daquv.quvi.fixture;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.dto.setting.Setting;

import static com.daquv.quvi.fixture.TestConstants.*;

/**
 * Setting 테스트 픽스처
 */
public final class SettingFixtures {

    private SettingFixtures() {
    }

    public static Setting createDefaultSetting() {
        return createSetting(ConnectionFixtures.createPostgresConnection());
    }

    public static Setting createSetting(DbSource dbConnection) {
        return Setting.builder()
                .userId(USER_ID)
                .universeId(dbConnection == null ? null : dbConnection.getId())
                .build();
    }

    public static Setting createSettingWithoutDb() {
        return Setting.builder()
                .userId(USER_ID)
                .build();
    }
}
