package com.daquv.quviagent.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quviagent.identity.PersonKey;

/**
 * boundary — 사람의 화면 선호는 한 DB 에 저장되고, 두 인스턴스가 그 DB 를 보면 한쪽이 고른 값을 다른 쪽이 안다. 값은 quvi-data 가 같은
 * 설정을 두는 자리(계정 줄·채팅 화면 설정 줄)에 quvi-data 의 이름과 값으로 있어, web_quvi 가 고른 것을 읽고 web_quvi 가 읽을 것을 쓴다.
 * invariant — 허용 밖의 키·값은 저장되지 않고, 사람마다 자기 줄만 읽고 쓴다.
 */
@SpringBootTest
class UserSettingServiceTest {

    private static final PersonKey ADA = new PersonKey("ada");
    private static final PersonKey BOB = new PersonKey("bob");

    @Autowired
    private UserSettingService service;
    @Autowired
    private QuringUserSettingRepository repository;
    @Autowired
    private QuringUserScreenChoiceRepository accounts;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM quvi_chat_user_setting");
        for (PersonKey person : new PersonKey[] {ADA, BOB}) {
            jdbc.update("DELETE FROM quvi_user WHERE user_id = ?", person.userId());
            jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm) VALUES (?, '', ?)", person.userId(),
                    person.userId());
        }
    }

    @Test
    void aPersonWhoChoseNothingHasNoKeys() {
        assertThat(service.chosen(ADA)).isEmpty();
    }

    @Test
    void aChoiceOneInstanceSavesIsSeenByTheOther() {
        UserSettingService instanceA = new UserSettingService(repository, accounts, transactionManager);
        UserSettingService instanceB = new UserSettingService(repository, accounts, transactionManager);

        instanceA.save(ADA, Map.of("language", "en", "chatSide", "right"));

        assertThat(instanceB.chosen(ADA)).containsOnly(Map.entry("language", "en"), Map.entry("chatSide", "right"));

        instanceB.save(ADA, Map.of("chatSide", "left"));

        assertThat(instanceA.chosen(ADA)).containsEntry("chatSide", "left").containsEntry("language", "en");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_chat_user_setting", Integer.class)).isEqualTo(1);
    }

    @Test
    void aPersonNeverReadsOrWritesAnotherPersonsRows() {
        service.save(ADA, Map.of("language", "en", "clock", "12h"));

        assertThat(service.chosen(BOB)).isEmpty();

        service.save(BOB, Map.of("language", "ko", "clock", "24h"));

        assertThat(service.chosen(ADA)).containsEntry("language", "en").containsEntry("clock", "12h");
        assertThat(service.chosen(BOB)).containsEntry("language", "ko").containsEntry("clock", "24h");
    }

    @Test
    void anUnknownKeyIsRejectedAndNothingIsStored() {
        Map<String, String> changes = new LinkedHashMap<>();
        changes.put("language", "en");
        changes.put("clock", "12h");
        changes.put("fontSize", "large");

        assertThatThrownBy(() -> service.save(ADA, changes)).isInstanceOf(SettingRejectedException.class);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_chat_user_setting", Integer.class)).isZero();
        assertThat(service.chosen(ADA)).isEmpty();
    }

    @Test
    void aValueOutsideTheAllowedSetIsRejectedAndTheOldChoiceStays() {
        service.save(ADA, Map.of("language", "ko"));

        assertThatThrownBy(() -> service.save(ADA, Map.of("language", "fr"))).isInstanceOf(SettingRejectedException.class);
        assertThatThrownBy(() -> service.save(ADA, Map.of("theme", "Dark"))).isInstanceOf(SettingRejectedException.class);
        assertThatThrownBy(() -> service.save(ADA, Map.of("timeZone", "KST"))).isInstanceOf(SettingRejectedException.class);
        assertThatThrownBy(() -> service.save(ADA, Map.of("chatSide", "center"))).isInstanceOf(SettingRejectedException.class);
        assertThatThrownBy(() -> service.save(ADA, Map.of("resultPlace", "tab"))).isInstanceOf(SettingRejectedException.class);
        assertThatThrownBy(() -> service.save(ADA, Map.of("followUps", "yes"))).isInstanceOf(SettingRejectedException.class);
        assertThatThrownBy(() -> service.save(ADA, Map.of("effort", "max"))).isInstanceOf(SettingRejectedException.class);

        assertThat(service.chosen(ADA)).containsOnly(Map.entry("language", "ko"));
    }

    @Test
    void aPaletteStandsOverTheSharedLightOrDarkAndGivesWayWhenThatIsChangedElsewhere() {
        service.save(ADA, Map.of("theme", "dracula"));
        assertThat(service.chosen(ADA)).containsOnly(Map.entry("theme", "dracula"));

        jdbc.update("UPDATE quvi_user SET ui_theme = 'WHITE' WHERE user_id = ?", ADA.userId());
        assertThat(service.chosen(ADA)).as("web_quvi changed it to light").containsOnly(Map.entry("theme", "light"));

        service.save(ADA, Map.of("theme", "dark"));
        assertThat(service.chosen(ADA)).as("plain dark, not the palette left from before").containsOnly(Map.entry("theme", "dark"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quvi_chat_user_setting", Integer.class)).isZero();
    }

    @Test
    void answerSqlFoldedIsKeptAsTrueOrFalseAndNothingElse() {
        service.save(ADA, Map.of("answerSqlFolded", "true"));

        assertThatThrownBy(() -> service.save(ADA, Map.of("answerSqlFolded", "yes")))
                .isInstanceOf(SettingRejectedException.class);
        assertThatThrownBy(() -> service.save(ADA, Map.of("answerSqlFolded", "TRUE")))
                .isInstanceOf(SettingRejectedException.class);

        assertThat(service.chosen(ADA)).containsOnly(Map.entry("answerSqlFolded", "true"));
        service.save(ADA, Map.of("answerSqlFolded", "false"));
        assertThat(service.chosen(ADA)).containsOnly(Map.entry("answerSqlFolded", "false"));
    }

    @Test
    void chatPaneWidthIsKeptAsWholeCssPixelsAndNothingElse() {
        service.save(ADA, Map.of("chatPaneWidth", "448px"));

        for (String bad : new String[] {"448", "28rem", "447.5px", "0px", "-10px", "448PX", "123456px"}) {
            assertThatThrownBy(() -> service.save(ADA, Map.of("chatPaneWidth", bad))).as(bad)
                    .isInstanceOf(SettingRejectedException.class);
        }

        assertThat(service.chosen(ADA)).containsOnly(Map.entry("chatPaneWidth", "448px"));
    }

    @Test
    void nullUnchoosesAKeyAndAnUnknownKeyIsRejectedEvenWithNull() {
        service.save(ADA, Map.of("language", "ko", "timeZone", "Asia/Seoul"));
        Map<String, String> clear = new LinkedHashMap<>();
        clear.put("timeZone", null);

        service.save(ADA, clear);

        assertThat(service.chosen(ADA)).containsOnly(Map.entry("language", "ko"));
        Map<String, String> unknown = new LinkedHashMap<>();
        unknown.put("fontSize", null);
        assertThatThrownBy(() -> service.save(ADA, unknown)).isInstanceOf(SettingRejectedException.class);
    }

    @Test
    void aStoredRowOutsideTheAllowedSetCountsAsNotChosen() {
        jdbc.update("UPDATE quvi_user SET ui_language = 'fr' WHERE user_id = ?", ADA.userId());
        jdbc.update("INSERT INTO quvi_chat_user_setting (user_id, setting_key, setting_value, updated_at) "
                + "VALUES (?, ?, ?, CURRENT_TIMESTAMP)", ADA.userId(), "chat_side", "center");
        jdbc.update("INSERT INTO quvi_chat_user_setting (user_id, setting_key, setting_value, updated_at) "
                + "VALUES (?, ?, ?, CURRENT_TIMESTAMP)", ADA.userId(), "fontSize", "large");

        assertThat(service.chosen(ADA)).isEmpty();
    }

    // web_quvi 가 고른 화면 설정 — quvi-data 가 두는 그대로(계정 줄의 언어·밝기·기본 Effort, 채팅 화면 설정 줄의 snake_case 키).
    @Test
    void whatWebQuviChoseIsWhatTheQuringReads() {
        jdbc.update("UPDATE quvi_user SET ui_language = 'en', ui_theme = 'BLACK', effort_preset_default = 'high'"
                + " WHERE user_id = ?", ADA.userId());
        for (String[] row : new String[][] {{"chat_side", "right"}, {"result_place", "chat"}, {"follow_ups", "off"},
                {"db_column_labels", "true"}, {"answer_sql_folded", "false"}, {"chat_pane_width", "447.5px"}}) {
            jdbc.update("INSERT INTO quvi_chat_user_setting (user_id, setting_key, setting_value, updated_at) "
                    + "VALUES (?, ?, ?, CURRENT_TIMESTAMP)", ADA.userId(), row[0], row[1]);
        }

        assertThat(service.chosen(ADA)).containsOnly(Map.entry("language", "en"), Map.entry("theme", "dark"),
                Map.entry("effort", "high"), Map.entry("chatSide", "right"), Map.entry("resultPlace", "chat"),
                Map.entry("followUps", "off"), Map.entry("dbColumnLabels", "true"),
                Map.entry("answerSqlFolded", "false"), Map.entry("chatPaneWidth", "448px"));
    }

    // 쓴 것은 web_quvi 가 읽는 자리와 이름이다. 밝기는 설정 줄에 두지 않는다 — quvi-data 가 기동마다 그 키의 줄을 지운다.
    @Test
    void whatTheQuringSavesIsWhereWebQuviReadsIt() {
        service.save(ADA, Map.of("language", "ko", "theme", "dark", "effort", "low", "chatSide", "right",
                "followUps", "off", "chatPaneWidth", "448px"));

        assertThat(jdbc.queryForMap("SELECT ui_language, ui_theme, effort_preset_default FROM quvi_user WHERE user_id = ?",
                ADA.userId())).containsEntry("UI_LANGUAGE", "ko").containsEntry("UI_THEME", "BLACK")
                .containsEntry("EFFORT_PRESET_DEFAULT", "low");
        assertThat(jdbc.queryForList("SELECT setting_key FROM quvi_chat_user_setting WHERE user_id = ?", String.class,
                ADA.userId())).containsExactlyInAnyOrder("chat_side", "follow_ups", "chat_pane_width");

        Map<String, String> clear = new LinkedHashMap<>();
        clear.put("theme", null);
        clear.put("chatSide", null);
        service.save(ADA, clear);

        assertThat(jdbc.queryForObject("SELECT ui_theme FROM quvi_user WHERE user_id = ?", String.class, ADA.userId()))
                .isNull();
        assertThat(service.chosen(ADA)).doesNotContainKeys("theme", "chatSide").containsEntry("language", "ko");
    }

    @Test
    void personKeyNeedsAUserId() {
        assertThatThrownBy(() -> new PersonKey("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PersonKey(null, "Ada")).isInstanceOf(IllegalArgumentException.class);
    }
}
