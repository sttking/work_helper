package com.daquv.quviagent.remotedir;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.store.SessionStore;

/**
 * invariant — 자주 쓴 곳 are the {@code server:dir} pairs the person's own conversations hold, each counted once per
 * conversation: the most used first, a tie by the latest attach, then by name. Another person's conversations and a deleted
 * conversation do not count, a server no longer offered is left out, and at most twenty are answered.
 *
 * Rule: RD-C9
 */
@SpringBootTest
class RecentPlacesTest {

    @Autowired
    private SessionStore sessions;
    @Autowired
    private QuringSessionRemoteDirRepository rows;
    @Autowired
    private SessionRemoteDirs remoteDirs;
    @Autowired
    private JdbcTemplate jdbc;

    private static final LocalDateTime T0 = LocalDateTime.of(2026, 12, 1, 9, 0);

    private String conversation(String owner) {
        String id = "c-" + UUID.randomUUID();
        sessions.open(id, null, "nativeloop", owner);
        return id;
    }

    private void attach(String session, String alias, String host, String dir, int minute) {
        rows.save(new QuringSessionRemoteDir(session, alias, host, dir, T0.plusMinutes(minute)));
    }

    @Test
    void theMostUsedComeFirstThenTheLatestAndOnlyMineAndOnlyOffered() {
        String me = "recent-" + UUID.randomUUID() + "@example.com";
        String other = "other-" + UUID.randomUUID() + "@example.com";
        String a = conversation(me);
        String b = conversation(me);
        String c = conversation(me);
        String deleted = conversation(me);
        String theirs = conversation(other);
        attach(a, "acme", "acme", "/srv/a", 1);
        attach(b, "acme", "acme", "/srv/a", 2);
        attach(a, "box", "box-1", "~/work", 3);
        attach(c, "logs", "box-1", "/var/log", 9);
        attach(c, "gone", "retired", "/srv", 10);
        attach(deleted, "box", "box-1", "~/work", 11);
        attach(deleted, "box-2", "box-1", "/opt", 12);
        attach(theirs, "box", "box-1", "~/work", 13);
        jdbc.update("UPDATE quring_session SET deleted_at = ? WHERE session_id = ?", LocalDateTime.now(ZoneOffset.UTC), deleted);

        List<SessionRemoteDirs.RecentDir> recent = remoteDirs.recent(me, Set.of("acme", "box-1"));

        assertThat(recent).extracting(r -> r.host() + ":" + r.dir() + "×" + r.uses())
                .containsExactly("acme:/srv/a×2", "box-1:/var/log×1", "box-1:~/work×1");
        assertThat(recent.get(0).lastAt()).isEqualTo("2026-12-01T09:02:00Z");
    }

    @Test
    void atMostTwentyAreAnswered() {
        String me = "many-" + UUID.randomUUID() + "@example.com";
        String session = conversation(me);
        for (int i = 0; i < SessionRemoteDirs.RECENT_MAX + 5; i++) {
            attach(session, "d" + i, "box-1", "/srv/d" + i, i);
        }

        List<SessionRemoteDirs.RecentDir> recent = remoteDirs.recent(me, Set.of("box-1"));

        assertThat(recent).hasSize(SessionRemoteDirs.RECENT_MAX);
        assertThat(recent.get(0).dir()).as("a tie goes to the latest").isEqualTo("/srv/d" + (SessionRemoteDirs.RECENT_MAX + 4));
    }
}
