package com.daquv.quviagent.screentext;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * invariant — the first start carries each Universe's earlier chat screen words (empty-screen heading, input hint,
 * footnote, in both languages) to quring's own place once: a spot a person already set there is never overwritten, a
 * second start changes nothing, a word too long for the place stays in quvi's table, and neither the log nor the Audit
 * Log carries a word — only counts.
 *
 * Rule: LLM-I27, CW-I22
 */
// 로그를 붙잡는다 — 옆 클래스가 Spring 컨텍스트를 띄우면 logback 이 다시 초기화되며 붙인 appender 가 떨어진다.
@Isolated
@SpringBootTest
class ScreenTextImportTest {

    private static final String HEADING = "What shall we look at first?";

    @Autowired
    private ScreenTextImport step;
    @Autowired
    private JdbcTemplate jdbc;

    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Logger logger;

    @BeforeEach
    void anEarlierQuvi() {
        clear();
        jdbc.update("INSERT INTO quvi_universe_config (universe_id, chat_empty_heading_ko, chat_empty_heading_en,"
                + " chat_input_placeholder_en, chat_footnote_ko) VALUES (7, '무엇부터 볼까요?', ?, 'Ask the data',"
                + " '  이 답은 참고용입니다  ')", HEADING);
        jdbc.update("INSERT INTO quvi_universe_config (universe_id) VALUES (8)");
        jdbc.update("INSERT INTO quvi_universe_config (universe_id, chat_footnote_en) VALUES (0, 'deployment row')");
        logs.start();
        logger = (Logger) LoggerFactory.getLogger(ScreenTextImport.class);
        logger.addAppender(logs);
    }

    @AfterEach
    void detach() {
        logger.detachAppender(logs);
        clear();
    }

    @Test
    void eachWordTheEarlierUniverseSetLandsOnItsSpotAndLanguageAndNothingElse() {
        assertThat(step.run()).isTrue();

        assertThat(words()).containsExactlyInAnyOrder("7 emptyHeading ko 무엇부터 볼까요?",
                "7 emptyHeading en " + HEADING, "7 inputHint en Ask the data", "7 footnote ko 이 답은 참고용입니다");
    }

    @Test
    void aSpotAPersonAlreadySetIsNotOverwrittenAndASecondStartChangesNothing() {
        jdbc.update("INSERT INTO quring_universe_screen_text (universe_id, spot, lang, text_value, updated_by,"
                + " updated_at) VALUES (7, 'emptyHeading', 'en', 'Mine', 'sam', CURRENT_TIMESTAMP)");

        assertThat(step.run()).isTrue();
        assertThat(words()).contains("7 emptyHeading en Mine").doesNotContain("7 emptyHeading en " + HEADING)
                .hasSize(4);

        jdbc.update("DELETE FROM quring_audit_log");
        assertThat(step.run()).isTrue();
        assertThat(words()).hasSize(4);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log", Integer.class)).isZero();
    }

    @Test
    void aWordTooLongForThePlaceStaysBehindAndTheRestAreCarried() {
        jdbc.update("UPDATE quvi_universe_config SET chat_footnote_en = ? WHERE universe_id = 8", "가".repeat(200));

        assertThat(step.run()).isTrue();

        assertThat(words()).hasSize(4);
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .anyMatch(m -> m.contains("carried 4 screen word(s)") && m.contains("1 too long"));
    }

    @Test
    void theLogAndTheAuditLogCarryNoWord() {
        step.run();

        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
                .noneMatch(m -> m.contains(HEADING) || m.contains("Ask the data") || m.contains("참고용"));
        assertThat(jdbc.queryForList("SELECT target FROM quring_audit_log WHERE verb = 'SETTING_CHANGED'",
                String.class)).containsExactly("setting:screen-text:first-start:4");
    }

    private List<String> words() {
        return jdbc.queryForList("SELECT universe_id, spot, lang, text_value FROM quring_universe_screen_text"
                + " ORDER BY universe_id, spot, lang").stream().map(ScreenTextImportTest::line).toList();
    }

    private static String line(Map<String, Object> r) {
        return r.get("UNIVERSE_ID") + " " + r.get("SPOT") + " " + r.get("LANG") + " " + r.get("TEXT_VALUE");
    }

    private void clear() {
        jdbc.update("DELETE FROM quring_universe_screen_text");
        jdbc.update("DELETE FROM quvi_universe_config");
        jdbc.update("DELETE FROM quring_audit_log");
    }
}
