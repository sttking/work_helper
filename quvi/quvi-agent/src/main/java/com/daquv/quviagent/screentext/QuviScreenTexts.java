package com.daquv.quviagent.screentext;

import java.util.ArrayList;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * quvi-data 의 Universe 설정에 남은 옛 채팅 화면 문구(빈 화면 제목·입력 안내·꼬리말, 한국어·영어)를 읽는 유일한 자리 — 첫 기동이 한 번 읽는다
 * (LLM-I27). quring 은 이 칸들을 쓰지 않는다.
 *
 * <p>트랩: 여기 말고 quvi-data 의 Universe 설정 표를 읽는 코드를 두지 않는다 — {@code QuringTableBoundaryTest} 가 허락한 자리만 읽는다.
 */
@Component
class QuviScreenTexts {

    /** 한 Universe 의 한 자리·언어에 적힌 문구 — 비어 있던 칸은 줄이 되지 않는다. */
    record Entry(long universeId, ScreenSpot spot, String lang, String text) {
    }

    private static final String READ = "SELECT universe_id, chat_empty_heading_ko, chat_empty_heading_en,"
            + " chat_input_placeholder_ko, chat_input_placeholder_en, chat_footnote_ko, chat_footnote_en"
            + " FROM quvi_universe_config WHERE universe_id <> 0 ORDER BY universe_id";

    private final JdbcTemplate jdbc;

    QuviScreenTexts(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @throws org.springframework.dao.DataAccessException 표를 읽지 못했다 — 부르는 쪽이 다음 기동에 다시 본다 */
    List<Entry> read() {
        List<Entry> out = new ArrayList<>();
        jdbc.query(READ, rs -> {
            long id = rs.getLong("universe_id");
            add(out, id, ScreenSpot.EMPTY_HEADING, "ko", rs.getString("chat_empty_heading_ko"));
            add(out, id, ScreenSpot.EMPTY_HEADING, "en", rs.getString("chat_empty_heading_en"));
            add(out, id, ScreenSpot.INPUT_HINT, "ko", rs.getString("chat_input_placeholder_ko"));
            add(out, id, ScreenSpot.INPUT_HINT, "en", rs.getString("chat_input_placeholder_en"));
            add(out, id, ScreenSpot.FOOTNOTE, "ko", rs.getString("chat_footnote_ko"));
            add(out, id, ScreenSpot.FOOTNOTE, "en", rs.getString("chat_footnote_en"));
        });
        return List.copyOf(out);
    }

    private static void add(List<Entry> out, long universeId, ScreenSpot spot, String lang, String text) {
        if (text != null && !text.isBlank()) {
            out.add(new Entry(universeId, spot, lang, text.strip()));
        }
    }
}
