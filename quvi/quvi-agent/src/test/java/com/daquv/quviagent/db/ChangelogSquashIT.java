package com.daquv.quviagent.db;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * invariant — {@link ChangelogSquashContract} 를 {@code DB_URL} 이 가리키는 실제 DBMS 에서 본다. 시험마다 그 DB 의 {@code quvi_*} 표와
 * sequence 를 지우고 시작하고 끝에도 지운다 — 같은 DB 를 다음 단계의 {@link ChangelogApplyIT} 가 빈 DB 로 받는다.
 *
 * <p>실행: {@code script/integration-test.sh agent} 가 {@link ChangelogApplyIT} 앞에 따로 돌린다. 손으로는
 * {@code DB_URL=… mvn test -Dgroups=dialect -Dtest=ChangelogSquashIT}.
 */
@Tag("dialect")
@EnabledIfEnvironmentVariable(named = "DB_URL", matches = ".+")
class ChangelogSquashIT extends ChangelogSquashContract {

    @Override
    Connection freshDatabase() throws Exception {
        Connection conn = connect();
        empty(conn);
        return conn;
    }

    @AfterEach
    void leaveTheDatabaseEmpty() throws Exception {
        try (Connection conn = connect()) {
            empty(conn);
        }
    }

    // Liquibase 의 dropAll 은 쓰지 않는다 — 추적 표 이름을 바꾼 DB 에서 Oracle 의 lock 표를 지우다 NullPointerException 으로 멈춘다.
    // sequence 도 Liquibase 의 snapshot 으로 찾지 않는다 — Oracle 에서 사전을 훑느라 끝나지 않는다. fixture 가 만든 이름을 읽어 지운다.
    // 시험의 표와 sequence 는 모두 quvi_*·quring_* 이고 FK 가 없어 차례 없이 지운다.
    private static void empty(Connection conn) throws Exception {
        List<String> tables = new ArrayList<>();
        try (ResultSet rs = conn.getMetaData().getTables(conn.getCatalog(), conn.getSchema(), "%",
                new String[] {"TABLE"})) {
            while (rs.next()) {
                String name = rs.getString("TABLE_NAME");
                String folded = name.toLowerCase(Locale.ROOT);
                // seq_quvi_* 는 sequence 가 없는 MySQL 에서만 표다.
                if (folded.startsWith("quvi_") || folded.startsWith("quring_") || folded.startsWith("seq_quvi_")) {
                    tables.add(name);
                }
            }
        }
        try (Statement st = conn.createStatement()) {
            st.setQueryTimeout(60);
            // Oracle 은 지운 표를 휴지통(BIN$…)에 두고 그 index 까지 사전에 남긴다 — 표 예순 개를 지운 DB 에서 Liquibase 의 index 조회가
            // 분 단위로 느려져 접은 체인의 적용이 끝나지 않았다. PURGE 로 휴지통에 두지 않는다.
            String purge = conn.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT).contains("oracle")
                    ? " PURGE" : "";
            for (String table : tables) {
                st.executeUpdate("DROP TABLE " + table + purge);
            }
            if (!purge.isEmpty()) {
                // 접기 전 체인이 스스로 지운 표(옛 사람 표 등)는 PURGE 없이 지워져 휴지통에 남는다 — 그것까지 비운다.
                st.executeUpdate("PURGE RECYCLEBIN");
            }
            for (String sequence : fixtureSequences()) {
                try {
                    st.executeUpdate("DROP SEQUENCE " + sequence);
                } catch (SQLException absent) {
                    // 이 DB 에 없는 sequence 다.
                }
            }
        }
    }

    private static List<String> fixtureSequences() throws Exception {
        List<String> names = new ArrayList<>();
        Pattern create = Pattern.compile("<createSequence\\s+sequenceName=\"([a-z_0-9]+)\"");
        Matcher fixture = Pattern.compile("<include file=\"(db/quvi-[a-z-]+\\.xml)\"").matcher(resource(SQUASHED));
        while (fixture.find()) {
            Matcher m = create.matcher(resource(fixture.group(1)));
            while (m.find()) {
                names.add(m.group(1));
            }
        }
        return names;
    }

    private static String resource(String path) throws Exception {
        try (InputStream in = ChangelogSquashIT.class.getResourceAsStream("/" + path)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Connection connect() throws Exception {
        return DriverManager.getConnection(System.getenv("DB_URL"), env("DB_USER", "testuser"), env("DB_PASS", "testpw"));
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isEmpty() ? fallback : value;
    }
}
