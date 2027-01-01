package com.daquv.quviagent.mcpregistry;

import java.util.ArrayList;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * quvi-data 에 남은 옛 MCP Server 등록을 읽는 유일한 자리 — 첫 기동이 한 번 읽는다(LLM-I27). quring 은 이 표를 쓰지 않는다.
 *
 * <p>트랩: 비밀({@code oauth_client_secret_enc})과 OAuth client 는 읽지 않는다 — 사람마다의 옛 동의는 옛 quvi 의 OAuth client 에 묶여 옮길 수
 * 없고, quring 의 등록은 키·토큰을 두지 않는다(PID-I36). 여기 말고 이 표를 읽는 코드를 두지 않는다 — {@code QuringTableBoundaryTest} 가
 * 이 파일 하나만 허락한다.
 */
@Component
class QuviMcpServers {

    /** 옮길 수 있는 한 줄 — 켜진 HTTP 등록의 이름과 주소. */
    record Row(long id, String alias, String endpoint) {
    }

    /** @param notCarried 옮기지 않는 줄 수 — HTTP 가 아닌 것(WEBHOOK·STDIO)과 꺼진 것 */
    record Source(List<Row> http, int notCarried) {
    }

    private static final String READ = "SELECT id, alias, endpoint, transport, enabled FROM quvi_mcp_server ORDER BY id";

    private final JdbcTemplate jdbc;

    QuviMcpServers(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @throws org.springframework.dao.DataAccessException 표를 읽지 못했다 — 부르는 쪽이 다음 기동에 다시 본다 */
    Source read() {
        List<Row> http = new ArrayList<>();
        int[] notCarried = {0};
        jdbc.query(READ, rs -> {
            if ("HTTP".equals(rs.getString("transport")) && rs.getBoolean("enabled")) {
                http.add(new Row(rs.getLong("id"), rs.getString("alias"), rs.getString("endpoint")));
            } else {
                notCarried[0]++;
            }
        });
        return new Source(List.copyOf(http), notCarried[0]);
    }
}
