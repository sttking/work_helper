package com.daquv.quviagent.settings;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.extern.slf4j.Slf4j;

/**
 * quvi-data 의 Universe 설정에 남은 옛 채팅 화면 자리별 하한선({@code chat_surface_floors}, 자리 키 → 하한선 이름의 성긴 JSON)을 읽는
 * 유일한 자리 — 첫 기동이 한 번 읽는다(LLM-I27). quring 은 이 칸을 쓰지 않는다.
 *
 * <p>트랩: 여기 말고 quvi-data 의 Universe 설정 표를 읽는 코드를 두지 않는다 — {@code QuringTableBoundaryTest} 가 허락한 자리만 읽는다.
 */
@Slf4j
@Component
class QuviChatFloors {

    /** @param floors quring 에 화면이 있는 자리의 정해진 하한선 — 자리마다 있을 때만 */
    record Universe(long universeId, Map<ChatSurface, ChatUiFloor> floors, int otherSpots) {
    }

    private static final String READ = "SELECT universe_id, chat_surface_floors FROM quvi_universe_config"
            + " WHERE universe_id <> 0 AND chat_surface_floors IS NOT NULL ORDER BY universe_id";

    // quvi-data 가 결과 내보내기를 갈라 내기 전의 키 — 그 Universe 의 설정을 다시 저장하기 전까지 값이 이 키에 남아 있다.
    private static final String EARLIER_EXPORT = "dataExport";

    private final JdbcTemplate jdbc;

    QuviChatFloors(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @throws org.springframework.dao.DataAccessException 표를 읽지 못했다 — 부르는 쪽이 다음 기동에 다시 본다 */
    List<Universe> read() {
        List<Universe> out = new ArrayList<>();
        jdbc.query(READ, rs -> {
            long id = rs.getLong("universe_id");
            JsonNode parsed;
            try {
                parsed = JsonMappers.DEFAULT.readTree(rs.getString("chat_surface_floors"));
            } catch (Exception e) {
                log.warn("[chat-floors-import] a Universe's stored floors could not be read; it is left out: {}",
                        e.getClass().getSimpleName());
                return;
            }
            if (parsed == null || !parsed.isObject()) {
                return;
            }
            Map<ChatSurface, ChatUiFloor> floors = new EnumMap<>(ChatSurface.class);
            // 제 키에 적힌 값이 있으면 모르는 이름이어도 옛 키를 보지 않는다 — quvi-data 가 읽는 순서다.
            boolean exportInherits = !parsed.hasNonNull(ChatSurface.RESULT_EXPORT.key());
            int other = 0;
            for (Map.Entry<String, JsonNode> e : parsed.properties()) {
                ChatSurface surface = exportInherits && EARLIER_EXPORT.equals(e.getKey())
                        ? ChatSurface.RESULT_EXPORT : ChatSurface.byKey(e.getKey());
                ChatUiFloor floor = e.getValue().isTextual() ? ChatUiFloor.of(e.getValue().asText(), null) : null;
                if (surface == null) {
                    other++;
                } else if (floor != null) {
                    floors.put(surface, floor);
                }
            }
            out.add(new Universe(id, floors, other));
        });
        return List.copyOf(out);
    }
}
