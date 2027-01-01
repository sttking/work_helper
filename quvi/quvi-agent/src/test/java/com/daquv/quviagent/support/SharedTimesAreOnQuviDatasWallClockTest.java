package com.daquv.quviagent.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.TimeZone;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.account.People;

import jakarta.persistence.Convert;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Table;
import jakarta.persistence.metamodel.EntityType;

/**
 * invariant — every time quring keeps in a table it shares with quvi-data is on quvi-data's wall clock, whichever column it
 * is: the instant quvi-data judges an account's expiry, revocation and deletion by is the instant quring wrote.
 * incident 2026-12-27(#12670): the account columns were left out, so quvi-data stopped an account 18 hours before the
 * expiry quring had set.
 *
 * Rule: PID-A1, PID-I9
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=https://data.example/mcp/data", "quvi.agent.login.signup-enabled=true"})
@AutoConfigureMockMvc
class SharedTimesAreOnQuviDatasWallClockTest {

    @Autowired
    private EntityManagerFactory entities;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private People people;

    @Test
    void everyTimeColumnOfASharedTableHasTheConverter() {
        List<String> bare = new ArrayList<>();
        int seen = 0;
        for (EntityType<?> e : entities.getMetamodel().getEntities()) {
            Table table = e.getJavaType().getAnnotation(Table.class);
            if (table == null || !table.name().startsWith("quvi_")) {
                continue;
            }
            for (var field : e.getJavaType().getDeclaredFields()) {
                if (field.getType() != LocalDateTime.class) {
                    continue;
                }
                seen++;
                Convert convert = field.getAnnotation(Convert.class);
                if (convert == null || convert.converter() != QuviDataWallClock.class) {
                    bare.add(table.name() + "." + field.getName());
                }
            }
        }
        assertThat(seen).isGreaterThan(14);
        assertThat(bare).isEmpty();
    }

    @Test
    void anExpirySetHereIsTheSameInstantForQuviData() {
        for (String t : List.of("quvi_user", "quvi_user_role")) {
            jdbc.update("DELETE FROM " + t);
        }
        for (String id : List.of("root", "ada")) {
            jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, must_change_password, link_entry_allowed,"
                    + " ui_probe_allowed) VALUES (?, '', ?, 0, 0, 0)", id, id);
        }
        jdbc.update("INSERT INTO quvi_user_role (user_role_id, user_id, role_cd, source_cd, granted_by, granted_at)"
                + " VALUES (?, 'root', 'ACCESS_ADMIN', 'DIRECT', 'test', CURRENT_TIMESTAMP)", Ids.newLong());
        Instant expiry = Instant.now().plus(5, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);

        people.changeExpiry("root", "ada", expiry.toEpochMilli());

        Instant asQuviDataReadsIt = jdbc.queryForObject("SELECT expires_at FROM quvi_user WHERE user_id = 'ada'",
                (row, n) -> row.getTimestamp(1, Calendar.getInstance(TimeZone.getTimeZone("Asia/Seoul"))).toInstant());
        assertThat(asQuviDataReadsIt).isEqualTo(expiry);
    }
}
