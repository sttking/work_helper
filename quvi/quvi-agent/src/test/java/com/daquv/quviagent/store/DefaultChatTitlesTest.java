package com.daquv.quviagent.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * invariant — a default chat still bearing the title the app once gave it bears the name of now after a start, whether or not
 * its person keeps it on; a title a person chose, and any other conversation's title, stay as they are.
 */
@SpringBootTest
class DefaultChatTitlesTest {

    @Autowired
    private DefaultChatTitles titles;
    @Autowired
    private SessionStore store;
    @Autowired
    private SubSessionStore links;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void onlyTheTitleTheAppGaveADefaultChatIsChanged() {
        String korean = defaultChat("기본 채팅");
        String english = defaultChat("Default chat");
        String chosen = defaultChat("우리 팀 기본 채팅");
        String ordinary = titled("기본 채팅", "person:" + UUID.randomUUID());

        titles.run(null);
        titles.run(null);

        assertThat(title(korean)).isEqualTo("에이전트");
        assertThat(title(english)).isEqualTo("Agent");
        assertThat(title(chosen)).isEqualTo("우리 팀 기본 채팅");
        assertThat(title(ordinary)).isEqualTo("기본 채팅");
    }

    private String defaultChat(String title) {
        String person = "person:" + UUID.randomUUID();
        String session = titled(title, person);
        assertThat(links.claimDefaultChat(person, null, session)).isTrue();
        return session;
    }

    private String titled(String title, String person) {
        String session = "conv-" + UUID.randomUUID();
        store.open(session, null, "nativeloop", person);
        assertThat(store.rename(session, title)).isTrue();
        return session;
    }

    private String title(String session) {
        return jdbc.queryForObject("SELECT title FROM quring_session WHERE session_id = ?", String.class, session);
    }
}
